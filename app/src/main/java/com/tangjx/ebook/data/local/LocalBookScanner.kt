/**
 * 本地书籍扫描模块：兼容不同 Android 版本的存储访问机制（MediaStore、传统外部存储、
 * SAF 目录授权），枚举 txt 文件并提供按编码读取文本内容的能力。
 */
package com.tangjx.ebook.data.local

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import com.tangjx.ebook.data.model.ScannedTxtFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** 负责扫描设备中的 txt 文件并读取其文本内容。 */
class LocalBookScanner(private val context: Context) {

    /** Android 10 及以上通过 MediaStore 查询公共目录下的 txt 文件，按大小降序返回。 */
    suspend fun scanMediaStore(): List<ScannedTxtFile> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@withContext emptyList()
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.RELATIVE_PATH
        )
        val selection = "${MediaStore.Files.FileColumns.DATA} LIKE '%.txt' OR " +
            "${MediaStore.Files.FileColumns.MIME_TYPE} = 'text/plain'"
        val result = mutableListOf<ScannedTxtFile>()
        runCatching {
            context.contentResolver.query(
                collection, projection, selection, null,
                "${MediaStore.Files.FileColumns.SIZE} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Files.FileColumns._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val dataCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val sizeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.SIZE)
                val relCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.RELATIVE_PATH)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    val path = cursor.getString(dataCol) ?: ""
                    val relative = cursor.getString(relCol) ?: ""
                    val uri = ContentUris.withAppendedId(collection, id).toString()
                    result.add(
                        ScannedTxtFile(
                            name = name,
                            path = path,
                            size = cursor.getLong(sizeCol),
                            uri = uri,
                            displayPath = relative.ifBlank { File(path).parent ?: "" }
                        )
                    )
                }
            }
        }
        result
    }

    /** Android 9 及以下直接遍历常见目录（Download/Documents/Books），最多递归 3 层。 */
    suspend fun scanLegacyStorage(): List<ScannedTxtFile> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return@withContext emptyList()
        val root = Environment.getExternalStorageDirectory()
        val candidates = listOf(
            File(root, "Download"),
            File(root, "Documents"),
            File(root, "Books"),
            root
        )
        val result = mutableListOf<ScannedTxtFile>()
        val visited = mutableSetOf<String>()
        candidates.forEach { dir ->
            if (dir.isDirectory) collectTxtFiles(dir, 3, result, visited)
        }
        result.distinctBy { it.path }.sortedByDescending { it.size }
    }

    /** 递归收集目录中的 txt 文件；visited 防止符号链接导致的循环遍历，跳过 Android 系统目录。 */
    private fun collectTxtFiles(
        dir: File,
        depth: Int,
        out: MutableList<ScannedTxtFile>,
        visited: MutableSet<String>
    ) {
        if (depth < 0 || !dir.isDirectory || !visited.add(dir.absolutePath)) return
        if (dir.name.equals("Android", ignoreCase = true)) return
        runCatching {
            dir.listFiles()?.forEach { file ->
                if (file.isDirectory) {
                    collectTxtFiles(file, depth - 1, out, visited)
                } else if (file.isFile && file.name.endsWith(".txt", ignoreCase = true)) {
                    out.add(
                        ScannedTxtFile(
                            name = file.name,
                            path = file.absolutePath,
                            size = file.length(),
                            uri = Uri.fromFile(file).toString(),
                            displayPath = file.parent ?: ""
                        )
                    )
                }
            }
        }
    }

    /** 扫描用户通过 SAF 授权的目录树（含子目录）。 */
    suspend fun scanTreeUri(treeUri: Uri): List<ScannedTxtFile> = withContext(Dispatchers.IO) {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return@withContext emptyList()
        val result = mutableListOf<ScannedTxtFile>()
        walkDocumentFile(root, result, "")
        result.sortedByDescending { it.size }
    }

    /** 递归遍历 DocumentFile 目录树，收集 txt 文件。 */
    private fun walkDocumentFile(dir: DocumentFile, out: MutableList<ScannedTxtFile>, path: String) {
        if (!dir.isDirectory) return
        runCatching {
            dir.listFiles().forEach { child ->
                val name = child.name ?: return@forEach
                if (child.isDirectory) {
                    walkDocumentFile(child, out, "$path/$name")
                } else if (child.isFile && name.endsWith(".txt", ignoreCase = true)) {
                    out.add(
                        ScannedTxtFile(
                            name = name,
                            path = "$path/$name",
                            size = child.length(),
                            uri = child.uri.toString(),
                            displayPath = path
                        )
                    )
                }
            }
        }
    }

    /**
     * 读取 URI 指向的 txt 内容并识别编码。
     * 兼容 file:// 与 content:// 两种 URI：Android 7+ 的 ContentResolver 无法打开 file://，
     * 故 file:// 直接走 FileInputStream，避免旧版扫描路径导入失败。
     * @return 解码后的正文与实际使用的编码名
     */
    suspend fun readText(uri: String, encoding: String? = null): Pair<String, String> =
        withContext(Dispatchers.IO) {
            val parsed = Uri.parse(uri)
            val bytes = if (parsed.scheme == "file") {
                val path = parsed.path ?: throw IllegalStateException("无法读取文件：$uri")
                File(path).inputStream().use { it.readBytes() }
            } else {
                context.contentResolver.openInputStream(parsed)?.use { it.readBytes() }
                    ?: throw IllegalStateException("无法读取文件：$uri")
            }
            val detected = EncodingDetector.detectName(bytes)
            val resolved = if (encoding.isNullOrBlank()) detected else encoding
            EncodingDetector.decode(bytes, resolved) to resolved
        }
}
