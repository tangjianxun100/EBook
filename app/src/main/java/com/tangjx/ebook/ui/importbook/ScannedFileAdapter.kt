/**
 * 本地扫描文件适配器：展示扫描到的 txt 文件Checkbox列表，
 * 以文件 URI 为键记录勾选状态，变化后回调已选集合。
 */
package com.tangjx.ebook.ui.importbook

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.tangjx.ebook.data.model.ScannedTxtFile
import com.tangjx.ebook.databinding.ItemScannedFileBinding
import com.tangjx.ebook.ui.common.formatFileSize

/** 勾选状态变化时把当前已选 URI 集合回调给页面。 */
class ScannedFileAdapter(
    private val onSelectionChanged: (Set<String>) -> Unit
) : RecyclerView.Adapter<ScannedFileAdapter.ViewHolder>() {

    private var files: List<ScannedTxtFile> = emptyList()
    private val selected = mutableSetOf<String>()

    /** 更新扫描结果并同步已选数量。 */
    fun submitList(items: List<ScannedTxtFile>) {
        files = items
        notifyDataSetChanged()
        onSelectionChanged(selected.toSet())
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemScannedFileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(files[position])
    }

    override fun getItemCount(): Int = files.size

    /** 绑定单个文件行，点击整行也可切换勾选。 */
    inner class ViewHolder(private val binding: ItemScannedFileBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(file: ScannedTxtFile) {
            binding.textName.text = file.name
            binding.textPath.text = file.displayPath.ifBlank { file.path }
            binding.textSize.text = formatFileSize(file.size)
            binding.checkSelect.isChecked = file.uri in selected
            binding.checkSelect.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked) selected.add(file.uri) else selected.remove(file.uri)
                onSelectionChanged(selected.toSet())
            }
            binding.root.setOnClickListener {
                binding.checkSelect.isChecked = !binding.checkSelect.isChecked
            }
        }
    }
}
