/** Android 平台基于 SharedPreferences 的阅读设置存储实现。 */
package com.tangjx.ebook.data.settings

import android.content.Context

/** 将 [SettingsBackend] 委托给应用级 SharedPreferences。 */
class AndroidSettingsBackend(context: Context) : SettingsBackend {
    private val prefs = context.applicationContext.getSharedPreferences("reader_settings", Context.MODE_PRIVATE)

    override fun getFloat(key: String, default: Float): Float = prefs.getFloat(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default
    override fun putFloat(key: String, value: Float) { prefs.edit().putFloat(key, value).apply() }
    override fun putBoolean(key: String, value: Boolean) { prefs.edit().putBoolean(key, value).apply() }
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
    override fun apply() = Unit
}
