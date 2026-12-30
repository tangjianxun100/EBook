/**
 * 阅读配色模块：将 [ReaderTheme] 映射为具体的背景色、正文色、高亮色等调色板，
 * 供阅读页绘制与工具栏配色同步使用。
 */
package com.tangjx.ebook.reader

import android.content.Context
import androidx.core.content.ContextCompat
import com.tangjx.ebook.R
import com.tangjx.ebook.data.model.ReaderTheme

/** 一套完整的阅读界面配色。 */
data class ReaderPalette(
    val background: Int,
    val text: Int,
    val secondaryText: Int,
    val highlight: Int,
    val toolbarBackground: Int,
    val isDark: Boolean
)

/** 根据主题枚举解析对应颜色资源。 */
object ReaderThemeColors {
    fun resolve(context: Context, theme: ReaderTheme): ReaderPalette = when (theme) {
        ReaderTheme.DAY -> ReaderPalette(
            background = color(context, R.color.reader_day_bg),
            text = color(context, R.color.reader_day_text),
            secondaryText = color(context, R.color.ink_secondary),
            highlight = color(context, R.color.highlight),
            toolbarBackground = color(context, R.color.surface),
            isDark = false
        )

        ReaderTheme.CREAM -> ReaderPalette(
            background = color(context, R.color.reader_cream_bg),
            text = color(context, R.color.reader_cream_text),
            secondaryText = color(context, R.color.ink_secondary),
            highlight = color(context, R.color.highlight),
            toolbarBackground = color(context, R.color.surface_variant),
            isDark = false
        )

        ReaderTheme.GREEN -> ReaderPalette(
            background = color(context, R.color.reader_green_bg),
            text = color(context, R.color.reader_green_text),
            secondaryText = color(context, R.color.primary_dark),
            highlight = color(context, R.color.highlight),
            toolbarBackground = color(context, R.color.reader_green_bg),
            isDark = false
        )

        ReaderTheme.NIGHT -> ReaderPalette(
            background = color(context, R.color.reader_night_bg),
            text = color(context, R.color.reader_night_text),
            secondaryText = color(context, R.color.ink_muted),
            highlight = color(context, R.color.accent_amber),
            toolbarBackground = color(context, R.color.night_surface),
            isDark = true
        )
    }

    private fun color(context: Context, resId: Int): Int =
        ContextCompat.getColor(context, resId)
}
