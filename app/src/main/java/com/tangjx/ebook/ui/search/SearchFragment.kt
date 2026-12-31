/**
 * 网络搜书页面：按关键字跨已启用书源搜索书籍，支持按书源筛选，
 * 点击结果弹出书籍详情面板（简介、目录预览）并可将书籍加入书架。
 */
package com.tangjx.ebook.ui.search

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tangjx.ebook.EBookApp
import com.tangjx.ebook.R
import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.data.model.Chapter
import com.tangjx.ebook.data.model.NetworkBookInfo
import com.tangjx.ebook.databinding.DialogBookDetailBinding
import com.tangjx.ebook.databinding.FragmentSearchBinding
import com.tangjx.ebook.databinding.ItemSearchResultBinding
import com.tangjx.ebook.databinding.ItemSourceChipBinding
import com.tangjx.ebook.source.NetworkBookService
import com.tangjx.ebook.ui.common.toast
import kotlinx.coroutines.launch

/** 网络搜索 Fragment，activeSourceId 为 0 表示展示全部书源结果。 */
class SearchFragment : Fragment() {

    private var _binding: FragmentSearchBinding? = null
    private val binding get() = _binding!!
    private lateinit var resultAdapter: ResultAdapter
    private lateinit var chipAdapter: ChipAdapter
    private val network = NetworkBookService()

    private var sources: List<BookSource> = emptyList()
    private var results: List<NetworkBookInfo> = emptyList()
    private var activeSourceId: Long = 0L
    private var keyword: String = ""
    /** 当前展示的书籍详情弹窗，需在视图销毁时关闭以避免 Window 泄漏。 */
    private var detailDialog: BottomSheetDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        resultAdapter = ResultAdapter { showDetail(it) }
        binding.recyclerResults.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerResults.adapter = resultAdapter

        chipAdapter = ChipAdapter { id ->
            activeSourceId = id
            renderResults()
        }
        binding.recyclerSourceChips.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.recyclerSourceChips.adapter = chipAdapter

        binding.btnSearch.setOnClickListener { performSearch() }
        binding.editKeyword.setOnEditorActionListener { _, _, _ ->
            performSearch()
            true
        }
        binding.swipeRefresh.setOnRefreshListener { performSearch() }
        loadSources()
    }

    override fun onResume() {
        super.onResume()
        loadSources()
    }

    /** 重新读取书源列表并更新书源筛选芯片。 */
    private fun loadSources() {
        val repository = EBookApp.from(requireActivity().application).repository
        viewLifecycleOwner.lifecycleScope.launch {
            sources = repository.getAllSources()
            chipAdapter.submitList(sources.filter { it.enabled }, activeSourceId)
            if (results.isEmpty()) {
                binding.emptyViewText.text = if (sources.isEmpty()) "请先到「书源」页导入书源" else getString(R.string.empty_search)
                binding.emptyView.visibility = View.VISIBLE
            }
        }
    }

    /** 校验输入与书源后并发搜索所有启用书源。 */
    private fun performSearch() {
        keyword = binding.editKeyword.text.toString().trim()
        if (keyword.isBlank()) {
            requireContext().toast("请输入书名或作者")
            return
        }
        val enabled = sources.filter { it.enabled }
        if (enabled.isEmpty()) {
            requireContext().toast("请先在「书源」页导入并启用书源")
            return
        }
        binding.swipeRefresh.isRefreshing = true
        binding.emptyViewText.text = "正在搜索…"
        binding.emptyView.visibility = View.VISIBLE
        viewLifecycleOwner.lifecycleScope.launch {
            val outcome = network.searchAll(enabled, keyword)
            results = outcome.books
            if (context == null) return@launch
            binding.swipeRefresh.isRefreshing = false
            renderResults()
            if (results.isEmpty()) {
                // 区分「网络/规则失败」与「正常但无匹配」，避免一律提示更换关键词
                binding.emptyViewText.text = if (outcome.hasFailure) {
                    val sample = outcome.errors.take(2).joinToString("；")
                    "搜索失败（${outcome.failedSources.size} 个书源异常）：$sample"
                } else {
                    "未找到相关书籍，试试更换书源或关键词"
                }
            }
        }
    }

    /** 按当前选中的书源芯片过滤搜索结果。 */
    private fun renderResults() {
        val shown = if (activeSourceId == 0L) results else results.filter { it.sourceId == activeSourceId }
        resultAdapter.submitList(shown)
        binding.emptyView.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
    }

    /** 展示书籍详情底部面板，异步补全简介与目录预览并提供「加入书架」操作。 */
    private fun showDetail(info: NetworkBookInfo) {
        val ctx = context ?: return
        // 关闭上一个详情弹窗，避免快速点击多个结果时叠加多个 Window
        detailDialog?.dismiss()
        val dialog = BottomSheetDialog(ctx)
        detailDialog = dialog
        val sheetBinding = DialogBookDetailBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)
        dialog.setOnDismissListener { if (detailDialog === dialog) detailDialog = null }
        sheetBinding.textTitle.text = info.name
        sheetBinding.textAuthor.text = if (info.author.isBlank()) "作者未知" else "作者：${info.author}"
        sheetBinding.textIntro.text = info.intro.ifBlank { "暂无简介" }
        sheetBinding.textTocPreview.text = "正在获取目录…"

        val source = sources.firstOrNull { it.id == info.sourceId }
        viewLifecycleOwner.lifecycleScope.launch {
            val detail = if (source != null) runCatching { network.fetchBookDetail(source, info) }.getOrDefault(info)
            else info
            // 视图可能在网络请求期间销毁，用 context 判空避免访问已解绑的 binding
            if (context == null) return@launch
            sheetBinding.textTitle.text = detail.name
            sheetBinding.textAuthor.text = if (detail.author.isBlank()) "作者未知" else "作者：${detail.author}"
            sheetBinding.textIntro.text = detail.intro.ifBlank { "暂无简介" }

            val toc = if (source != null) {
                runCatching { network.fetchToc(source, detail.bookUrl, detail.tocUrl) }.getOrDefault(emptyList())
            } else emptyList()
            sheetBinding.textTocPreview.text = if (toc.isEmpty()) {
                "未获取到目录，加入书架后可重试"
            } else {
                "共 ${toc.size} 章 · " + toc.take(3).joinToString(" / ") { it.title }
            }

            sheetBinding.btnAddShelf.setOnClickListener {
                if (source == null) {
                    context?.toast("未找到对应书源")
                    return@setOnClickListener
                }
                sheetBinding.btnAddShelf.isEnabled = false
                sheetBinding.btnAddShelf.text = "正在加入书架…"
                viewLifecycleOwner.lifecycleScope.launch {
                    val app = activity?.application ?: return@launch
                    val chapters = toc.mapIndexed { index, item ->
                        Chapter(bookId = 0, index = index, title = item.title, url = item.url)
                    }
                    val repository = EBookApp.from(app).repository
                    repository.addNetworkBook(detail, chapters)
                    detailDialog?.dismiss()
                    context?.toast("《${detail.name}》已加入书架")
                }
            }
        }
        dialog.show()
    }

    override fun onDestroyView() {
        // 视图销毁时先关闭弹窗，防止 Dialog 的 Window 持有 Activity 造成泄漏
        detailDialog?.dismiss()
        detailDialog = null
        super.onDestroyView()
        _binding = null
    }

    /** 搜索结果列表适配器。 */
    private inner class ResultAdapter(
        private val onClick: (NetworkBookInfo) -> Unit
    ) : RecyclerView.Adapter<ResultAdapter.ViewHolder>() {
        private var items: List<NetworkBookInfo> = emptyList()
        fun submitList(list: List<NetworkBookInfo>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemSearchResultBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position])
        override fun getItemCount(): Int = items.size

        inner class ViewHolder(private val b: ItemSearchResultBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(info: NetworkBookInfo) {
                b.textName.text = info.name
                b.textAuthor.text = info.author.ifBlank { "作者未知" }
                b.textSource.text = info.sourceName
                b.textIntro.text = info.intro.ifBlank { "暂无简介" }
                b.textIntro.visibility = if (info.intro.isNotBlank()) View.VISIBLE else View.GONE
                b.root.setOnClickListener { onClick(info) }
            }
        }
    }

    /** 书源筛选芯片适配器，第 0 项为「全部书源」。 */
    private inner class ChipAdapter(
        private val onClick: (Long) -> Unit
    ) : RecyclerView.Adapter<ChipAdapter.ViewHolder>() {
        private var items: List<BookSource> = emptyList()
        private var selected: Long = 0L

        fun submitList(list: List<BookSource>, selectedId: Long) {
            items = list
            selected = selectedId
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemSourceChipBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val isAll = position == 0
            val source = if (isAll) null else items[position - 1]
            val id = source?.id ?: 0L
            holder.b.textChip.text = source?.name ?: "全部书源"
            holder.b.textChip.setBackgroundColor(
                if (id == selected) android.graphics.Color.parseColor("#3B6E5C")
                else android.graphics.Color.parseColor("#EFE8DA")
            )
            holder.b.textChip.setTextColor(
                if (id == selected) android.graphics.Color.WHITE
                else android.graphics.Color.parseColor("#2B2620")
            )
            holder.b.root.setOnClickListener { onClick(id) }
        }

        override fun getItemCount(): Int = items.size + 1
        inner class ViewHolder(val b: ItemSourceChipBinding) : RecyclerView.ViewHolder(b.root)
    }
}
