/**
 * 书架列表适配器：以网格卡片展示书籍封面、来源角标与阅读进度，
 * 点击打开阅读器，长按触发移除确认。
 */
package com.tangjx.ebook.ui.bookshelf

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.tangjx.ebook.databinding.ItemBookBinding
import com.tangjx.ebook.data.model.Book
import com.tangjx.ebook.data.model.BookOrigin

/** 书籍卡片适配器，onOpen 处理打开，onLongClick 处理长按移除。 */
class BookAdapter(
    private val onOpen: (Book) -> Unit,
    private val onLongClick: (Book) -> Unit
) : RecyclerView.Adapter<BookAdapter.ViewHolder>() {

    private var books: List<Book> = emptyList()

    /** 更新数据并刷新列表。 */
    fun submitList(items: List<Book>) {
        books = items
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemBookBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(books[position])
    }

    override fun getItemCount(): Int = books.size

    /** 绑定单本书的卡片内容与交互事件。 */
    inner class ViewHolder(private val binding: ItemBookBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(book: Book) {
            binding.textCoverName.text = book.name
            binding.textName.text = book.name
            binding.textOrigin.text = if (book.origin == BookOrigin.LOCAL) "本地" else "网络"
            val progress = if (book.chapterCount > 0 && book.lastReadChapter in 0 until book.chapterCount) {
                (book.lastReadChapter + 1) * 100 / book.chapterCount
            } else 0
            binding.progressRead.progress = progress
            binding.textProgress.text = when {
                book.lastReadAt > 0 -> "读到第 ${book.lastReadChapter + 1} / ${book.chapterCount} 章"
                book.author.isNotBlank() -> book.author
                else -> "共 ${book.chapterCount} 章"
            }
            binding.root.setOnClickListener { onOpen(book) }
            binding.root.setOnLongClickListener {
                onLongClick(book)
                true
            }
        }
    }
}
