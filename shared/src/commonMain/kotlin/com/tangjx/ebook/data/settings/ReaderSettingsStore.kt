/**
 * 阅读设置存储模块：以跨平台键值对后端持久化字号、行距、配色、常亮等阅读偏好，
 * 平台层负责提供 SharedPreferences / 内存等具体实现，设置项映射逻辑在共享层复用。
 */
package com.tangjx.ebook.data.settings

import com.tangjx.ebook.data.model.ReaderSettings
import com.tangjx.ebook.data.model.ReaderTheme

/** 平台键值对存储接口，由各目标提供具体实现。 */
interface SettingsBackend {
    fun getFloat(key: String, default: Float): Float
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getString(key: String, default: String): String
    fun putFloat(key: String, value: Float)
    fun putBoolean(key: String, value: Boolean)
    fun putString(key: String, value: String)
    fun apply()
}

/** 阅读器偏好设置的读写封装，未设置项使用默认阅读参数。 */
class ReaderSettingsStore(private val backend: SettingsBackend) {

    /** 读取全部阅读设置，缺省时回退到默认值。 */
    fun get(): ReaderSettings = ReaderSettings(
        fontSize = backend.getFloat("font_size", 18f),
        lineSpacing = backend.getFloat("line_spacing", 1.6f),
        paragraphIndent = backend.getBoolean("paragraph_indent", true),
        theme = ReaderTheme.from(backend.getString("theme", ReaderTheme.CREAM.key)),
        brightnessFollowSystem = backend.getBoolean("brightness_follow_system", true),
        brightness = backend.getFloat("brightness", 0.85f),
        keepScreenOn = backend.getBoolean("keep_screen_on", false),
        pageTurnAnimation = backend.getBoolean("page_turn_animation", true)
    )

    /** 异步写入全部阅读设置。 */
    fun save(settings: ReaderSettings) {
        backend.putFloat("font_size", settings.fontSize)
        backend.putFloat("line_spacing", settings.lineSpacing)
        backend.putBoolean("paragraph_indent", settings.paragraphIndent)
        backend.putString("theme", settings.theme.key)
        backend.putBoolean("brightness_follow_system", settings.brightnessFollowSystem)
        backend.putFloat("brightness", settings.brightness)
        backend.putBoolean("keep_screen_on", settings.keepScreenOn)
        backend.putBoolean("page_turn_animation", settings.pageTurnAnimation)
        backend.apply()
    }
}
