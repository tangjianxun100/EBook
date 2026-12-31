/**
 * 书源管理页面：导入（剪贴板 JSON / 文件 / 订阅 URL）、启用或停用、测试与删除书源，
 * 导入时按站点 URL 去重，兼容「阅读」App 书源格式。
 */
package com.tangjx.ebook.ui.sources

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tangjx.ebook.EBookApp
import com.tangjx.ebook.R
import com.tangjx.ebook.data.model.BookSource
import com.tangjx.ebook.databinding.DialogImportSourceBinding
import com.tangjx.ebook.databinding.FragmentSourcesBinding
import com.tangjx.ebook.databinding.ItemSourceBinding
import com.tangjx.ebook.source.BookSourceParser
import com.tangjx.ebook.source.NetworkBookService
import com.tangjx.ebook.ui.common.toast
import kotlinx.coroutines.launch

/** 书源管理 Fragment。 */
class SourceFragment : Fragment() {

    private var _binding: FragmentSourcesBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: SourceAdapter
    private val network = NetworkBookService()
    private var sources: List<BookSource> = emptyList()
    /** 当前打开的弹窗，需在视图销毁时关闭以避免 Window 泄漏。 */
    private var activeDialog: android.app.Dialog? = null

    /** 从本地文件读取书源 JSON 文本后导入。 */
    private val pickSourceFile = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val ctx = context ?: return@registerForActivityResult
        if (uri != null) {
            val text = ctx.contentResolver.openInputStream(uri)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            }.orEmpty()
            importJson(text)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSourcesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = SourceAdapter(
            onToggle = { source, enabled ->
                val repository = EBookApp.from(requireActivity().application).repository
                viewLifecycleOwner.lifecycleScope.launch {
                    repository.setSourceEnabled(source.id, enabled)
                    loadSources()
                }
            },
            onTest = { source -> testSource(source) },
            onDelete = { source -> confirmDelete(source) }
        )
        binding.recyclerSources.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerSources.adapter = adapter
        binding.btnAddSource.setOnClickListener { showImportDialog() }
        loadSources()
    }

    override fun onResume() {
        super.onResume()
        loadSources()
    }

    /** 从仓库加载全部书源并刷新列表。 */
    private fun loadSources() {
        val repository = EBookApp.from(requireActivity().application).repository
        viewLifecycleOwner.lifecycleScope.launch {
            sources = repository.getAllSources()
            adapter.submitList(sources)
            binding.emptyView.visibility = if (sources.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    /** 弹出导入面板，支持粘贴 JSON、从文件导入或拉取订阅 URL。 */
    private fun showImportDialog() {
        val ctx = context ?: return
        activeDialog?.dismiss()
        val dialog = BottomSheetDialog(ctx)
        activeDialog = dialog
        val b = DialogImportSourceBinding.inflate(layoutInflater)
        dialog.setContentView(b.root)
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        b.btnPickFile.setOnClickListener { pickSourceFile.launch(arrayOf("*/*")) }
        b.btnImportUrl.setOnClickListener {
            val url = b.editSourceJson.text.toString().trim()
            if (!url.startsWith("http")) {
                context?.toast("请在输入框填写书源订阅地址")
                return@setOnClickListener
            }
            b.btnImportUrl.isEnabled = false
            viewLifecycleOwner.lifecycleScope.launch {
                val content = runCatching { network.client.fetch(url).body }.getOrNull()
                if (context == null) return@launch
                b.btnImportUrl.isEnabled = true
                if (content.isNullOrBlank()) context?.toast("获取订阅失败")
                else importJson(content, dialog)
            }
        }
        b.btnConfirmImport.setOnClickListener {
            importJson(b.editSourceJson.text.toString(), dialog)
        }
        dialog.show()
    }

    /** 解析书源 JSON 并按站点 URL 去重后保存，跳过重复项。 */
    private fun importJson(text: String, dialog: BottomSheetDialog? = null) {
        val parsed = BookSourceParser.parse(text)
        if (parsed.isEmpty()) {
            context?.toast("未能解析书源，请检查 JSON 格式")
            return
        }
        val app = activity?.application ?: return
        val repository = EBookApp.from(app).repository
        viewLifecycleOwner.lifecycleScope.launch {
            val existingUrls = repository.getAllSources().map { it.url }.toSet()
            val newOnes = parsed.filter { it.url !in existingUrls }
                .mapIndexed { idx, source -> source.copy(order = sources.size + idx) }
            newOnes.forEach { repository.saveSource(it) }
            dialog?.dismiss()
            context?.toast("导入成功 ${newOnes.size} 个书源${if (newOnes.size < parsed.size) "，跳过 ${parsed.size - newOnes.size} 个重复" else ""}")
            loadSources()
        }
    }

    /** 以关键字「测试」发起一次搜索，用返回结果数验证书源规则是否可用。 */
    private fun testSource(source: BookSource) {
        context?.toast("正在测试 ${source.name} …")
        viewLifecycleOwner.lifecycleScope.launch {
            val hits = runCatching { network.search(source, "测试") }.getOrDefault(emptyList())
            val status = if (source.searchUrl.isBlank()) "未配置搜索地址" else "测试返回 ${hits.size} 条结果"
            context?.toast("${source.name}：$status")
        }
    }

    /** 弹窗确认后删除书源。 */
    private fun confirmDelete(source: BookSource) {
        val ctx = context ?: return
        activeDialog?.dismiss()
        val dialog = AlertDialog.Builder(ctx)
            .setTitle("删除书源")
            .setMessage("确定删除「${source.name}」？")
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                val app = activity?.application ?: return@setPositiveButton
                val repository = EBookApp.from(app).repository
                viewLifecycleOwner.lifecycleScope.launch {
                    repository.deleteSource(source.id)
                    loadSources()
                }
            }
            .create()
        activeDialog = dialog
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        dialog.show()
    }

    override fun onDestroyView() {
        // 视图销毁时关闭弹窗，防止 Dialog 的 Window 持有 Activity 造成泄漏
        activeDialog?.dismiss()
        activeDialog = null
        super.onDestroyView()
        _binding = null
    }

    /** 书源卡片列表适配器，提供启用开关、测试与删除按钮。 */
    private inner class SourceAdapter(
        private val onToggle: (BookSource, Boolean) -> Unit,
        private val onTest: (BookSource) -> Unit,
        private val onDelete: (BookSource) -> Unit
    ) : RecyclerView.Adapter<SourceAdapter.ViewHolder>() {
        private var items: List<BookSource> = emptyList()
        fun submitList(list: List<BookSource>) {
            items = list
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            return ViewHolder(ItemSourceBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) = holder.bind(items[position])
        override fun getItemCount(): Int = items.size

        inner class ViewHolder(private val b: ItemSourceBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(source: BookSource) {
                b.textName.text = source.name
                b.textUrl.text = source.url
                b.textStatus.text = if (source.searchUrl.isBlank()) "未配置搜索规则" else
                    if (source.enabled) "已启用" else "已停用"
                b.switchEnabled.isChecked = source.enabled
                b.switchEnabled.setOnCheckedChangeListener { _, isChecked -> onToggle(source, isChecked) }
                b.btnTest.setOnClickListener { onTest(source) }
                b.btnDelete.setOnClickListener { onDelete(source) }
            }
        }
    }
}
