/**
 * 阅读器主界面：整合章节分页、翻页手势、目录抽屉、章内/全书搜索跳转、
 * 阅读设置（字号/行距/配色/常亮）、进度记忆与网络章节批量缓存。
 */
package com.tangjx.ebook.ui.reader

import android.graphics.Color
import android.os.Build
import android.util.Log
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tangjx.ebook.EBookApp
import com.tangjx.ebook.data.model.Book
import com.tangjx.ebook.data.model.BookOrigin
import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.data.model.ReaderSettings
import com.tangjx.ebook.data.model.ReaderTheme
import com.tangjx.ebook.data.model.SearchHit
import com.tangjx.ebook.databinding.ActivityReaderBinding
import com.tangjx.ebook.databinding.ItemChapterBinding
import com.tangjx.ebook.databinding.ItemSearchHitBinding
import com.tangjx.ebook.reader.ReaderPalette
import com.tangjx.ebook.reader.ReaderThemeColors
import com.tangjx.ebook.reader.TapZone
import com.tangjx.ebook.reader.paging.ChapterPaginator
import com.tangjx.ebook.reader.paging.PageLayout
import com.tangjx.ebook.reader.paging.PageSplitter
import com.tangjx.ebook.reader.paging.ReaderPage
import com.tangjx.ebook.reader.search.BookSearcher
import com.tangjx.ebook.source.OfflineCacheManager
import com.tangjx.ebook.ui.common.toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 沉浸式阅读 Activity，通过 EXTRA_BOOK_ID 接收要阅读的书籍主键。 */
class ReaderActivity : AppCompatActivity() {

    companion object {
        /** 启动阅读页时传入的书籍主键 Intent 键名。 */
        const val EXTRA_BOOK_ID = "book_id"
        private const val TAG = "ReaderActivity"
    }

    private lateinit var binding: ActivityReaderBinding
    private lateinit var book: Book
    private lateinit var settings: ReaderSettings
    private lateinit var chapters: List<Chapter>
    private lateinit var catalogPanel: View
    private lateinit var searchPanel: View
    private lateinit var settingsPanel: View

    private val paginator = ChapterPaginator()
    private lateinit var cacheManager: OfflineCacheManager
    /** 当前章节序号、当前页序号、当前章正文与分页结果。 */
    private var currentChapterIndex = 0
    private var currentPageIndex = 0
    private var currentText = ""
    private var pages: List<ReaderPage> = emptyList()
    /** 搜索命中待高亮的全文字符区间。 */
    private var highlightRange: IntRange? = null
    /** 上下工具栏是否显示；searchScopeAll 为 true 表示全书搜索，否则仅本章。 */
    private var uiVisible = false
    private var searchScopeAll = false

    private lateinit var chapterAdapter: ChapterAdapter
    private lateinit var hitAdapter: HitAdapter
    /** 跨章搜索跳转的延迟高亮任务，便于重新跳转时取消旧任务。 */
    private var pendingHighlightJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityReaderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        catalogPanel = binding.catalogPanel.root
        searchPanel = binding.searchPanel.root
        settingsPanel = binding.settingsPanel.root

        val app = EBookApp.from(application)
        cacheManager = OfflineCacheManager(app.repository)
        settings = app.settingsStore.get()

        val bookId = intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        lifecycleScope.launch {
            val loaded = app.repository.getBook(bookId)
            if (loaded == null) {
                toast("书籍不存在")
                finish()
                return@launch
            }
            book = loaded
            chapters = app.repository.getChapters(book.id)
            if (chapters.isEmpty()) {
                toast("未找到章节内容")
                finish()
                return@launch
            }
            setupViews()
            // 恢复上次阅读的章节与章内字符偏移
            loadChapter(book.lastReadChapter.coerceIn(0, chapters.lastIndex), book.lastReadOffset)
        }
    }

    /** 绑定翻页手势、工具栏按钮、目录/搜索/设置浮层与各类适配器。 */
    private fun setupViews() {
        binding.textBookName.text = book.name
        binding.btnCache.visibility = if (book.origin == BookOrigin.NETWORK) View.VISIBLE else View.GONE

        binding.pageView.onTap = { zone ->
            when (zone) {
                TapZone.CENTER -> toggleUi()
                TapZone.PREV -> turnPage(-1)
                TapZone.NEXT -> turnPage(1)
            }
        }
        binding.pageView.onSwipe = { zone ->
            if (zone == TapZone.PREV) turnPage(-1) else turnPage(1)
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnPrevChapter.setOnClickListener { loadChapter(currentChapterIndex - 1, 0) }
        binding.btnNextChapter.setOnClickListener { loadChapter(currentChapterIndex + 1, 0) }
        binding.btnCatalog.setOnClickListener { showCatalog() }
        binding.btnSearch.setOnClickListener { showSearchPanel() }
        binding.btnCache.setOnClickListener { cacheChapters() }

        // 拖动进度条按百分比定位当前章内页
        binding.sliderProgress.addOnChangeListener { _, value, fromUser ->
            if (fromUser && pages.isNotEmpty()) {
                currentPageIndex = ((value / 100f) * (pages.size - 1)).roundToInt()
                    .coerceIn(0, pages.lastIndex)
                highlightRange = null
                renderPage(saveProgress = true)
            }
        }
        binding.btnFontSmall.setOnClickListener { adjustFontSize(-1f) }
        binding.btnFontLarge.setOnClickListener { adjustFontSize(1f) }
        binding.btnReaderSettings.setOnClickListener { showSettingsPanel() }

        catalogPanel.setOnClickListener { hidePanels() }
        binding.searchPanel.btnCloseSearch.setOnClickListener { hidePanels() }
        binding.settingsPanel.sliderLineSpacing.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                settings = settings.copy(lineSpacing = value)
                EBookApp.from(application).settingsStore.save(settings)
                repaginateKeepOffset()
            }
        }
        binding.settingsPanel.btnFontMinus.setOnClickListener { adjustFontSize(-1f) }
        binding.settingsPanel.btnFontPlus.setOnClickListener { adjustFontSize(1f) }
        binding.settingsPanel.btnThemeDay.setOnClickListener { setTheme(ReaderTheme.DAY) }
        binding.settingsPanel.btnThemeCream.setOnClickListener { setTheme(ReaderTheme.CREAM) }
        binding.settingsPanel.btnThemeGreen.setOnClickListener { setTheme(ReaderTheme.GREEN) }
        binding.settingsPanel.btnThemeNight.setOnClickListener { setTheme(ReaderTheme.NIGHT) }
        binding.settingsPanel.switchKeepScreenOn.isChecked = settings.keepScreenOn
        binding.settingsPanel.switchKeepScreenOn.setOnCheckedChangeListener { _, checked ->
            settings = settings.copy(keepScreenOn = checked)
            EBookApp.from(application).settingsStore.save(settings)
            applyScreenOn()
        }

        binding.searchPanel.tabSearchScope.addOnTabSelectedListener(
            object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                    searchScopeAll = tab.position == 1
                }
                override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
                override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
            }
        )
        binding.searchPanel.editSearchInBook.setOnEditorActionListener { _, _, _ ->
            performInBookSearch()
            true
        }

        chapterAdapter = ChapterAdapter { index ->
            hidePanels()
            loadChapter(index, 0)
        }
        binding.catalogPanel.recyclerChapters.layoutManager = LinearLayoutManager(this)
        binding.catalogPanel.recyclerChapters.adapter = chapterAdapter

        hitAdapter = HitAdapter { hit ->
            jumpToHit(hit)
        }
        binding.searchPanel.recyclerHits.layoutManager = LinearLayoutManager(this)
        binding.searchPanel.recyclerHits.adapter = hitAdapter

        applyScreenOn()
    }

    /**
     * 加载并分页指定章节。
     * @param targetOffset 期望定位到的章内字符偏移（用于恢复进度或搜索跳转）
     */
    private fun loadChapter(index: Int, targetOffset: Int) {
        if (index < 0 || index >= chapters.size) {
            toast(if (index < 0) "已是第一章" else "已是最后一章")
            return
        }
        val chapter = chapters[index]
        lifecycleScope.launch {
            val result = runCatching { cacheManager.loadContent(book, chapter) }
            val content = result.getOrNull().orEmpty()
            currentChapterIndex = index
            currentText = when {
                content.isNotBlank() -> content
                result.isFailure -> {
                    // 读取异常不再被静默吞掉，记录日志并提示用户重新导入，而非误导为「本章暂无内容」
                    Log.e(TAG, "加载章节正文失败：bookId=${book.id}, chapterIndex=$index", result.exceptionOrNull())
                    "正文读取失败，请重新导入本书（原文件可能已移动或授权失效）"
                }
                book.origin == BookOrigin.NETWORK -> "本章内容获取失败，请检查书源或网络后重试"
                else -> "（本章暂无内容）"
            }
            highlightRange = null
            pages = paginator.paginate(
                text = currentText,
                chapterIndex = index,
                chapterTitle = chapter.title,
                layout = buildPageLayout()
            )
            currentPageIndex = PageSplitter.findPageIndex(pages, targetOffset)
            renderPage(saveProgress = true)
            chapterAdapter.submitList(chapters, currentChapterIndex)
        }
    }

    /** 翻页：页内越界时自动切换到上一章末页或下一章首页。 */
    private fun turnPage(delta: Int) {
        if (pages.isEmpty()) return
        val next = currentPageIndex + delta
        if (next in pages.indices) {
            currentPageIndex = next
            highlightRange = null
            renderPage(saveProgress = true)
        } else if (delta < 0) {
            loadChapter(currentChapterIndex - 1, Int.MAX_VALUE)
        } else {
            loadChapter(currentChapterIndex + 1, 0)
        }
    }

    /** 依据视图实测尺寸与阅读设置构造版面参数，字号换算为像素。 */
    private fun buildPageLayout(): PageLayout {
        val w = binding.pageView.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()
        val h = binding.pageView.height.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.heightPixels.toFloat()
        return PageLayout(
            viewWidth = w,
            viewHeight = h,
            paddingLeft = dp(20f),
            paddingRight = dp(20f),
            paddingTop = dp(24f),
            paddingBottom = dp(28f),
            fontSize = settings.fontSize * resources.displayMetrics.density,
            lineSpacingMultiplier = settings.lineSpacing,
            paragraphIndent = settings.paragraphIndent,
            showChapterTitle = true
        )
    }

    /** 绘制当前页并同步工具栏、进度条；saveProgress 为 true 时把当前偏移写入数据库。 */
    private fun renderPage(saveProgress: Boolean) {
        if (pages.isEmpty()) return
        val palette = ReaderThemeColors.resolve(this, settings.theme)
        val page = pages[currentPageIndex.coerceIn(0, pages.lastIndex)]
        binding.readerRoot.setBackgroundColor(palette.background)
        binding.pageView.render(page, pages.size, palette, buildPageLayout(), highlightRange)
        binding.textChapterName.text = chapters.getOrNull(currentChapterIndex)?.title.orEmpty()
        binding.textPageInfo.text = "${currentChapterIndex + 1}/${chapters.size} 章 · ${currentPageIndex + 1}/${pages.size} 页"
        binding.sliderProgress.value = if (pages.size > 1) currentPageIndex * 100f / (pages.size - 1) else 0f
        applyToolbarPalette(palette)
        if (saveProgress) {
            val bookId = book.id
            val chapterIndex = currentChapterIndex
            val offset = page.startOffset
            lifecycleScope.launch {
                EBookApp.from(application).repository.updateProgress(bookId, chapterIndex, offset)
            }
        }
    }

    /** 按配色同步工具栏背景、文字颜色与状态栏明暗。 */
    @Suppress("DEPRECATION")
    private fun applyToolbarPalette(palette: ReaderPalette) {
        val bg = palette.toolbarBackground
        binding.topBar.setBackgroundColor(bg)
        binding.bottomBar.setBackgroundColor(bg)
        val textColor = if (palette.isDark) Color.parseColor("#A8A59E") else Color.parseColor("#2B2620")
        binding.textBookName.setTextColor(textColor)
        binding.textChapterName.setTextColor(if (palette.isDark) Color.parseColor("#7D7972") else Color.parseColor("#6B6257"))
        binding.textPageInfo.setTextColor(textColor)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            window.statusBarColor = bg
            val flags = window.decorView.systemUiVisibility
            window.decorView.systemUiVisibility = if (palette.isDark) flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            else flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
    }

    /** 点击屏幕中央切换上下工具栏显隐，显示工具栏时收起其它浮层。 */
    private fun toggleUi() {
        uiVisible = !uiVisible
        binding.topBar.visibility = if (uiVisible) View.VISIBLE else View.GONE
        binding.bottomBar.visibility = if (uiVisible) View.VISIBLE else View.GONE
        if (uiVisible) hidePanels()
    }

    /** 关闭目录、搜索与设置三个浮层。 */
    private fun hidePanels() {
        catalogPanel.visibility = View.GONE
        searchPanel.visibility = View.GONE
        settingsPanel.visibility = View.GONE
    }

    /** 展示章节目录抽屉并高亮当前章。 */
    private fun showCatalog() {
        hidePanels()
        catalogPanel.visibility = View.VISIBLE
        uiVisible = false
        binding.topBar.visibility = View.GONE
        binding.bottomBar.visibility = View.GONE
        chapterAdapter.submitList(chapters, currentChapterIndex)
    }

    /** 展示章内/全书搜索浮层。 */
    private fun showSearchPanel() {
        hidePanels()
        searchPanel.visibility = View.VISIBLE
        uiVisible = false
        binding.topBar.visibility = View.GONE
        binding.bottomBar.visibility = View.GONE
    }

    /** 展示阅读设置浮层并同步当前字号与行距。 */
    private fun showSettingsPanel() {
        hidePanels()
        settingsPanel.visibility = View.VISIBLE
        binding.settingsPanel.textFontSize.text = "${settings.fontSize.toInt()}sp"
        binding.settingsPanel.sliderLineSpacing.value = settings.lineSpacing
    }

    /** 按当前搜索范围（本章/全书）执行关键字搜索并展示命中列表。 */
    private fun performInBookSearch() {
        val keyword = binding.searchPanel.editSearchInBook.text.toString().trim()
        if (keyword.isBlank()) return
        lifecycleScope.launch {
            val hits = if (searchScopeAll) {
                BookSearcher.searchAcross(
                    chapters = chapters,
                    loadText = { ch -> cacheManager.loadContent(book, ch) },
                    keyword = keyword
                )
            } else {
                BookSearcher.searchInText(
                    text = currentText,
                    keyword = keyword,
                    chapterIndex = currentChapterIndex,
                    chapterTitle = chapters[currentChapterIndex].title,
                    maxResults = 200
                )
            }
            hitAdapter.submitList(hits, keyword)
            if (hits.isEmpty()) toast("未找到「$keyword」")
        }
    }

    /** 跳转到命中项所在章节与页并高亮命中词；跨章时等待正文加载完成后再定位。 */
    private fun jumpToHit(hit: SearchHit) {
        hidePanels()
        if (hit.chapterIndex != currentChapterIndex) {
            loadChapter(hit.chapterIndex, hit.start)
            // 使用 lifecycleScope 延迟，Activity 销毁时自动取消，避免 postDelayed 持有 Activity
            pendingHighlightJob?.cancel()
            pendingHighlightJob = lifecycleScope.launch {
                delay(150)
                highlightRange = hit.start until hit.end
                currentPageIndex = PageSplitter.findPageIndex(pages, hit.start)
                renderPage(saveProgress = true)
            }
        } else {
            currentPageIndex = PageSplitter.findPageIndex(pages, hit.start)
            highlightRange = hit.start until hit.end
            renderPage(saveProgress = true)
        }
    }

    /** 调整字号（12~32sp）、持久化设置并重新分页。 */
    private fun adjustFontSize(delta: Float) {
        val size = (settings.fontSize + delta).coerceIn(12f, 32f)
        settings = settings.copy(fontSize = size)
        EBookApp.from(application).settingsStore.save(settings)
        binding.settingsPanel.textFontSize.text = "${size.toInt()}sp"
        repaginateKeepOffset()
    }

    /** 切换阅读配色并持久化。 */
    private fun setTheme(theme: ReaderTheme) {
        settings = settings.copy(theme = theme)
        EBookApp.from(application).settingsStore.save(settings)
        renderPage(saveProgress = false)
    }

    /** 版面参数改变后重新分页，并尽量保持当前阅读位置不变。 */
    private fun repaginateKeepOffset() {
        val offset = pages.getOrNull(currentPageIndex)?.startOffset ?: 0
        pages = paginator.paginate(currentText, currentChapterIndex, chapters[currentChapterIndex].title, buildPageLayout())
        currentPageIndex = PageSplitter.findPageIndex(pages, offset)
        renderPage(saveProgress = false)
    }

    /** 根据设置开关屏幕常亮标志。 */
    private fun applyScreenOn() {
        if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    /** 为网络书预下载当前章起后续 20 章正文，并刷新章节缓存状态。 */
    private fun cacheChapters() {
        if (book.origin != BookOrigin.NETWORK) return
        toast("正在缓存后续 20 章…")
        lifecycleScope.launch {
            val count = cacheManager.downloadChapters(book, currentChapterIndex, 20)
            toast("成功缓存 $count 章")
            chapters = EBookApp.from(application).repository.getChapters(book.id)
        }
    }

    /** dp 转 px。 */
    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    /** 目录抽屉章节列表适配器，高亮当前阅读章节。 */
    private inner class ChapterAdapter(
        private val onClick: (Int) -> Unit
    ) : RecyclerView.Adapter<ChapterAdapter.ViewHolder>() {
        private var items: List<Chapter> = emptyList()
        private var current: Int = 0

        fun submitList(list: List<Chapter>, currentIndex: Int) {
            items = list
            current = currentIndex
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemChapterBinding.inflate(layoutInflater, parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position], position == current)
        }

        override fun getItemCount(): Int = items.size

        inner class ViewHolder(private val b: ItemChapterBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(chapter: Chapter, selected: Boolean) {
                b.textChapter.text = chapter.title
                b.textChapter.setTextColor(if (selected) Color.parseColor("#3B6E5C") else Color.parseColor("#2B2620"))
                b.textChapter.textSize = if (selected) 15f else 14f
                b.root.setOnClickListener { onClick(chapter.index) }
            }
        }
    }

    /** 搜索命中列表适配器，用背景色高亮片段中的关键字。 */
    private inner class HitAdapter(
        private val onClick: (SearchHit) -> Unit
    ) : RecyclerView.Adapter<HitAdapter.ViewHolder>() {
        private var items: List<SearchHit> = emptyList()
        private var keyword: String = ""

        fun submitList(list: List<SearchHit>, query: String) {
            items = list
            keyword = query
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemSearchHitBinding.inflate(layoutInflater, parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position])
        override fun getItemCount(): Int = items.size

        inner class ViewHolder(private val b: ItemSearchHitBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(hit: SearchHit) {
                b.textChapterTitle.text = hit.chapterTitle
                val spannable = SpannableString(hit.snippet)
                var from = 0
                while (true) {
                    val idx = hit.snippet.indexOf(keyword, from, ignoreCase = true)
                    if (idx < 0) break
                    spannable.setSpan(
                        BackgroundColorSpan(Color.parseColor("#66D99A3B")),
                        idx, idx + keyword.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                    from = idx + keyword.length
                }
                b.textSnippet.text = spannable
                b.root.setOnClickListener { onClick(hit) }
            }
        }
    }
}
