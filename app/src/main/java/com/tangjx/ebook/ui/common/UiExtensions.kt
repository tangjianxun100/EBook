/**
 * 通用 UI 扩展模块：提供轻提示与文件大小格式化等跨界面复用工具。
 */
package com.tangjx.ebook.ui.common

import android.content.Context
import android.widget.Toast
import java.util.Locale

/** 显示一条 Toast 提示。 */
fun Context.toast(message: String, duration: Int = Toast.LENGTH_SHORT) {
    Toast.makeText(this, message, duration).show()
}

/** 将字节数格式化为易读的 B / KB / MB 文本。 */
fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.CHINA, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> String.format(Locale.CHINA, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
