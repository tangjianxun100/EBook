/**
 * 书架页面：按全部/本地/网络分类展示书籍网格，
 * 支持打开阅读、长按移除与入口跳转本地导入。
 */
package com.tangjx.ebook.ui.bookshelf

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import com.google.android.material.tabs.TabLayout
import com.tangjx.ebook.EBookApp
import com.tangjx.ebook.R
import com.tangjx.ebook.data.model.Book
import com.tangjx.ebook.data.model.BookOrigin
import com.tangjx.ebook.databinding.FragmentBookshelfBinding
import com.tangjx.ebook.ui.common.toast
import com.tangjx.ebook.ui.reader.ReaderActivity
import kotlinx.coroutines.launch

/** 书架 Fragment，filter 为 0/1/2 分别对应全部/本地/网络。 */
class BookshelfFragment : Fragment() {

    private var _binding: FragmentBookshelfBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: BookAdapter
    private var allBooks: List<Book> = emptyList()
    private var filter: Int = 0
    /** 当前打开的删除确认弹窗，需在视图销毁时关闭。 */
    private var confirmDialog: AlertDialog? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentBookshelfBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = BookAdapter(
            onOpen = { book ->
                startActivity(
                    Intent(requireContext(), ReaderActivity::class.java)
                        .putExtra(ReaderActivity.EXTRA_BOOK_ID, book.id)
                )
            },
            onLongClick = { book -> confirmDelete(book) }
        )
        binding.recyclerBooks.layoutManager = GridLayoutManager(requireContext(), 3)
        binding.recyclerBooks.adapter = adapter
        binding.btnImport.setOnClickListener {
            (activity as? com.tangjx.ebook.ui.main.MainActivity)?.openLocalImport()
        }

        listOf(
            getString(R.string.tab_all),
            getString(R.string.tab_local),
            getString(R.string.tab_network)
        ).forEach { binding.tabFilter.addTab(binding.tabFilter.newTab().setText(it)) }

        binding.tabFilter.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                filter = tab.position
                render()
            }

            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
        loadBooks()
    }

    override fun onResume() {
        super.onResume()
        loadBooks()
    }

    /** 从仓库异步加载全部书籍并刷新当前分类视图，可由外部（如导入完成）主动调用。 */
    fun loadBooks() {
        val app = activity?.application ?: return
        val repository = EBookApp.from(app).repository
        viewLifecycleOwner.lifecycleScope.launch {
            allBooks = repository.getAllBooks()
            if (context == null) return@launch
            render()
        }
    }

    /** 按当前分类过滤书籍并控制空状态插画显示。 */
    private fun render() {
        val filtered = when (filter) {
            1 -> allBooks.filter { it.origin == BookOrigin.LOCAL }
            2 -> allBooks.filter { it.origin == BookOrigin.NETWORK }
            else -> allBooks
        }
        adapter.submitList(filtered)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    /** 弹窗确认后从书架及数据库移除书籍（级联删除章节）。 */
    private fun confirmDelete(book: Book) {
        val ctx = context ?: return
        confirmDialog?.dismiss()
        val dialog = AlertDialog.Builder(ctx)
            .setTitle("移除书籍")
            .setMessage("确定从书架移除《${book.name}》？")
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                val app = activity?.application ?: return@setPositiveButton
                val repository = EBookApp.from(app).repository
                viewLifecycleOwner.lifecycleScope.launch {
                    repository.deleteBook(book.id)
                    loadBooks()
                    context?.toast("已移除")
                }
            }
            .create()
        confirmDialog = dialog
        dialog.setOnDismissListener { if (confirmDialog === dialog) confirmDialog = null }
        dialog.show()
    }

    override fun onDestroyView() {
        // 视图销毁时关闭弹窗，防止 Dialog 的 Window 持有 Activity 造成泄漏
        confirmDialog?.dismiss()
        confirmDialog = null
        super.onDestroyView()
        _binding = null
    }
}
