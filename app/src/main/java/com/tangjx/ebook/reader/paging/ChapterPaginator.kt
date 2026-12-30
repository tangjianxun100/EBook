/**
 * 章节分页入口模块：基于 Android Canvas 的 TextPaint 测量文字宽度，
 * 将单章正文切分为可在屏幕上逐页绘制的 [ReaderPage] 列表。
 */
package com.tangjx.ebook.reader.paging

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint

/** 用 Paint.measureText 实现的文本宽度测量器，供分页算法与单元测试共用接口。 */
class AndroidTextMeasurer(private val paint: Paint) : TextMeasurer {
    override fun measure(text: String): Float = paint.measureText(text)
}

/** 章节分页器：配置 measuring 画笔后委托 [PageSplitter] 完成排版。 */
class ChapterPaginator {
    private val measurePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT
    }

    /** 按当前版面参数将章节正文分页，字号随布局设置同步更新。 */
    fun paginate(
        text: String,
        chapterIndex: Int,
        chapterTitle: String,
        layout: PageLayout
    ): List<ReaderPage> {
        measurePaint.textSize = layout.fontSize
        return PageSplitter.split(
            text = text,
            chapterIndex = chapterIndex,
            chapterTitle = chapterTitle,
            layout = layout,
            measurer = AndroidTextMeasurer(measurePaint)
        )
    }
}
