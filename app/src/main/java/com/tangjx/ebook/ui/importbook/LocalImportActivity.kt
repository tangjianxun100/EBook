/**
 * 本地书籍导入页：提供自动扫描（MediaStore/旧存储）、SAF 选目录、手动选文件三种方式，
 * 展示扫描结果并支持多选后批量加入书架。
 */
package com.tangjx.ebook.ui.importbook

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.tangjx.ebook.EBookApp
import com.tangjx.ebook.data.model.ScannedTxtFile
import com.tangjx.ebook.databinding.ActivityLocalImportBinding
import com.tangjx.ebook.ui.common.toast
import kotlinx.coroutines.launch

/** 本地 txt 扫描与批量导入 Activity。 */
class LocalImportActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLocalImportBinding
    private lateinit var adapter: ScannedFileAdapter
    private var scannedFiles: List<ScannedTxtFile> = emptyList()
    private var selectedUris: Set<String> = emptySet()

    /** Android 9 及以下读取外部存储权限申请结果。 */
    private val requestPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) autoScan() else binding.textPermissionHint.text = "未授予存储权限，请使用「选择文件夹」导入"
    }

    /** SAF 目录授权结果：持久化读写权限后递归扫描该目录树。 */
    private val pickFolder = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { contentResolver.takePersistableUriPermission(uri, flags) }
            val repository = EBookApp.from(application).repository
            lifecycleScope.launch {
                val files = repository.scanner.scanTreeUri(uri)
                showFiles(files)
            }
        }
    }

    /** 多选文件结果：尝试持久化读授权，并通过 OpenableColumns 查询文件名与大小。 */
    private val pickFiles = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        // ACTION_OPEN_DOCUMENT 通常只授予临时权限，尽量请求持久化以便后续回退读取原文件
        uris.forEach { uri ->
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val files = uris.mapNotNull { uri -> describeUri(uri) }
        if (files.isNotEmpty()) showFiles(files)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLocalImportBinding.inflate(layoutInflater)
        setContentView(binding.root)

        adapter = ScannedFileAdapter { selected ->
            selectedUris = selected
            binding.textSelected.text = "已选 ${selected.size} 本"
        }
        binding.recyclerFiles.layoutManager = LinearLayoutManager(this)
        binding.recyclerFiles.adapter = adapter

        binding.btnBack.setOnClickListener { finish() }
        binding.btnScanAuto.setOnClickListener { autoScan() }
        binding.btnPickFolder.setOnClickListener { pickFolder.launch(null) }
        binding.btnPickFiles.setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
        binding.btnAddShelf.setOnClickListener { importSelected() }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            binding.textPermissionHint.text = "需要存储权限以扫描 Download / Documents 目录"
        }
    }

    /** 按系统版本选择 MediaStore 或传统遍历进行自动扫描，低版本先申请权限。 */
    private fun autoScan() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val permission = Manifest.permission.READ_EXTERNAL_STORAGE
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                requestPermission.launch(permission)
                return
            }
        }
        val repository = EBookApp.from(application).repository
        lifecycleScope.launch {
            val files = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                repository.scanner.scanMediaStore()
            } else {
                repository.scanner.scanLegacyStorage()
            }
            showFiles(files)
            if (files.isEmpty()) toast("未找到 txt 文件，可尝试选择文件夹")
        }
    }

    /** 按 URI 去重后刷新扫描列表与空状态。 */
    private fun showFiles(files: List<ScannedTxtFile>) {
        scannedFiles = files.distinctBy { it.uri }
        adapter.submitList(scannedFiles)
        binding.emptyView.visibility = if (scannedFiles.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
    }

    /** 从 SAF 返回的 URI 查询显示名与大小，构造文件描述。 */
    private fun describeUri(uri: Uri): ScannedTxtFile? {
        var name = ""
        var size = 0L
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        if (name.isBlank()) name = uri.lastPathSegment ?: "未命名.txt"
        return ScannedTxtFile(
            name = name,
            path = uri.toString(),
            size = size,
            uri = uri.toString(),
            displayPath = "手动选择"
        )
    }

    /** 将勾选的扫描结果交给仓库导入，成功后返回结果码通知书架刷新。 */
    private fun importSelected() {
        val chosen = scannedFiles.filter { it.uri in selectedUris }
        if (chosen.isEmpty()) {
            toast("请先勾选要导入的书籍")
            return
        }
        binding.btnAddShelf.isEnabled = false
        val repository = EBookApp.from(application).repository
        lifecycleScope.launch {
            val imported = repository.importLocalFiles(chosen)
            toast(if (imported.isEmpty()) "所选书籍已在书架中" else "成功加入书架 ${imported.size} 本")
            setResult(RESULT_OK)
            finish()
        }
    }
}
