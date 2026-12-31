/** JVM 平台基于内存 Map 的阅读设置存储实现，便于桌面端与单元测试使用。 */
package com.tangjx.ebook.data.settings

/** 进程内键值对存储，进程退出后不保留。 */
class InMemorySettingsBackend : SettingsBackend {
    private val values = mutableMapOf<String, Any>()

    @Suppress("UNCHECKED_CAST")
    override fun getFloat(key: String, default: Float): Float = values[key] as? Float ?: default
    @Suppress("UNCHECKED_CAST")
    override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as? Boolean ?: default
    override fun getString(key: String, default: String): String = values[key] as? String ?: default
    override fun putFloat(key: String, value: Float) { values[key] = value }
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun putString(key: String, value: String) { values[key] = value }
    override fun apply() = Unit
}
