/**
 * 主界面容器：通过底部导航切换书架、网络搜书、书源管理三个 Fragment，
 * 并提供本地导入入口，导入完成后刷新书架。
 */
package com.tangjx.ebook.ui.main

import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.tangjx.ebook.R
import com.tangjx.ebook.databinding.ActivityMainBinding
import com.tangjx.ebook.ui.bookshelf.BookshelfFragment
import com.tangjx.ebook.ui.importbook.LocalImportActivity
import com.tangjx.ebook.ui.search.SearchFragment
import com.tangjx.ebook.ui.sources.SourceFragment

/** 应用主 Activity，承载底部导航与三个主页面。 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val bookshelf = BookshelfFragment()
    private val search = SearchFragment()
    private val sources = SourceFragment()

    /** 监听本地导入页返回结果，成功导入时重新加载书架。 */
    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) bookshelf.loadBooks()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        replaceFragment(bookshelf)
        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_bookshelf -> replaceFragment(bookshelf)
                R.id.nav_search -> replaceFragment(search)
                R.id.nav_sources -> replaceFragment(sources)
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

    /** 替换容器中的当前 Fragment。 */
    private fun replaceFragment(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .commitAllowingStateLoss()
    }
}
