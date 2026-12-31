/**
 * 主界面容器：通过底部导航切换书架、网络搜书、书源管理三个 Fragment，
 * 并提供本地导入入口，导入完成后刷新书架。
 */
package com.tangjx.ebook.ui.main

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.tangjx.ebook.R
import com.tangjx.ebook.databinding.ActivityMainBinding
import com.tangjx.ebook.ui.bookshelf.BookshelfFragment
import com.tangjx.ebook.ui.importbook.LocalImportActivity
import com.tangjx.ebook.ui.search.SearchFragment
import com.tangjx.ebook.ui.sources.SourceFragment

/** 应用主 Activity，承载底部导航与三个主页面。 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    /** 监听本地导入页返回结果，成功导入时通过 FragmentManager 找到书架页刷新。 */
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            (supportFragmentManager.findFragmentByTag(TAG_BOOKSHELF) as? BookshelfFragment)?.loadBooks()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 恢复重建时仅恢复已存在的 Fragment，避免重复创建与多余实例
        if (supportFragmentManager.findFragmentByTag(TAG_BOOKSHELF) == null) {
            replaceFragment(BookshelfFragment(), TAG_BOOKSHELF)
        }
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_bookshelf -> replaceFragment(BookshelfFragment(), TAG_BOOKSHELF)
                R.id.nav_search -> replaceFragment(SearchFragment(), TAG_SEARCH)
                R.id.nav_sources -> replaceFragment(SourceFragment(), TAG_SOURCES)
            }
            // 悬浮导入按钮仅在书架页显示
            binding.fabImport.visibility = if (item.itemId == R.id.nav_bookshelf) android.view.View.VISIBLE
            else android.view.View.GONE
            true
        }
        binding.fabImport.setOnClickListener { openLocalImport() }
    }

    /** 打开本地 txt 导入页。 */
    fun openLocalImport() {
        importLauncher.launch(Intent(this, LocalImportActivity::class.java))
    }

    /**
     * 替换容器中的当前 Fragment：不持有 Fragment 字段，由 FragmentManager 管理生命周期，
     * 避免 Activity 强引用已销毁的 Fragment 导致其数据无法回收。
     */
    private fun replaceFragment(fragment: androidx.fragment.app.Fragment, tag: String) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment, tag)
            .commitAllowingStateLoss()
    }

    companion object {
        private const val TAG_BOOKSHELF = "bookshelf"
        private const val TAG_SEARCH = "search"
        private const val TAG_SOURCES = "sources"
    }
}
