/**
 * 阅读设置存储模块：使用 SharedPreferences 持久化字号、行距、配色、常亮等阅读偏好。
 */
package com.tangjx.ebook.data.settings

import android.content.Context
import com.tangjx.ebook.data.model.ReaderSettings
import com.tangjx.ebook.data.model.ReaderTheme

/** 阅读器偏好设置的读写封装，未设置项使用默认阅读参数。 */
class ReaderSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reader_settings", Context.MODE_PRIVATE)

    /** 读取全部阅读设置，缺省时回退到默认值。 */
    fun get(): ReaderSettings = ReaderSettings(
        fontSize = prefs.getFloat("font_size", 18f),
        lineSpacing = prefs.getFloat("line_spacing", 1.6f),
        paragraphIndent = prefs.getBoolean("paragraph_indent", true),
        theme = ReaderTheme.from(prefs.getString("theme", ReaderTheme.CREAM.key) ?: ""),
        brightnessFollowSystem = prefs.getBoolean("brightness_follow_system", true),
        brightness = prefs.getFloat("brightness", 0.85f),
        keepScreenOn = prefs.getBoolean("keep_screen_on", false),
        pageTurnAnimation = prefs.getBoolean("page_turn_animation", true)
    )

    /** 异步写入全部阅读设置。 */
    fun save(settings: ReaderSettings) {
        prefs.edit()
            .putFloat("font_size", settings.fontSize)
            .putFloat("line_spacing", settings.lineSpacing)
            .putBoolean("paragraph_indent", settings.paragraphIndent)
            .putString("theme", settings.theme.key)
            .putBoolean("brightness_follow_system", settings.brightnessFollowSystem)
            .putFloat("brightness", settings.brightness)
            .putBoolean("keep_screen_on", settings.keepScreenOn)
            .putBoolean("page_turn_animation", settings.pageTurnAnimation)
            .apply()
    }
}
