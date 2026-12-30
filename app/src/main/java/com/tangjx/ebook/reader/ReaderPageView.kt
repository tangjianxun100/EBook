/**
 * 阅读页自定义 View：用 Canvas 绘制章节标题、正文行、页脚与搜索命中高亮，
 * 并识别左右滑动翻页与三分区点击（左翻上页、中央呼出工具栏、右翻下页）。
 */
package com.tangjx.ebook.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.tangjx.ebook.reader.paging.PageLayout
import com.tangjx.ebook.reader.paging.ReaderPage

/** 点击/滑动对应的翻页方向区域。 */
enum class TapZone { PREV, NEXT, CENTER }

/** 全屏正文绘制与手势交互视图。 */
class ReaderPageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var page: ReaderPage? = null
    var totalPages: Int = 1
    var palette: ReaderPalette = ReaderThemeColors.resolve(context, com.tangjx.ebook.data.model.ReaderTheme.CREAM)
    var layoutConfig: PageLayout? = null
    var highlightRange: IntRange? = null
    var onTap: (TapZone) -> Unit = {}
    var onSwipe: (TapZone) -> Unit = {}

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.text
        typeface = Typeface.DEFAULT
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.text
        typeface = Typeface.DEFAULT_BOLD
        isFakeBoldText = true
    }
    private val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textAlign = Paint.Align.CENTER
    }
    private val highlightRect = RectF()

    private var downX = 0f
    private var downY = 0f

    /** 更新待绘制页与配色并触发重绘，highlightRange 为需要高亮的全文字符区间。 */
    fun render(
        page: ReaderPage?,
        totalPages: Int,
        palette: ReaderPalette,
        layout: PageLayout,
        highlightRange: IntRange? = null
    ) {
        this.page = page
        this.totalPages = totalPages
        this.palette = palette
        this.layoutConfig = layout
        this.highlightRange = highlightRange
        textPaint.color = palette.text
        titlePaint.color = palette.text
        footerPaint.color = palette.secondaryText
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(palette.background)
        val current = page ?: return
        val layout = layoutConfig ?: return
        textPaint.textSize = layout.fontSize
        titlePaint.textSize = layout.fontSize * 1.35f
        footerPaint.textSize = 12f

        // 每章第一页顶部绘制章节标题
        if (current.showTitle) {
            val titleY = layout.paddingTop + titlePaint.textSize
            canvas.drawText(current.chapterTitle, layout.paddingLeft, titleY, titlePaint)
        }

        current.lines.forEach { line ->
            val startX = layout.paddingLeft + line.indent
            canvas.drawText(line.text, startX, line.baseline, textPaint)
            val range = highlightRange
            // 仅当该行字符区间与高亮区间相交时绘制高亮
            if (range != null && range.first < range.last &&
                line.endOffset > range.first && line.startOffset < range.last
            ) {
                drawHighlight(canvas, line, startX, layout.fontSize, range)
            }
        }

        val footerText = "${current.chapterTitle}   ${current.pageIndex + 1}/$totalPages"
        canvas.drawText(
            footerText,
            width / 2f,
            height - layout.paddingBottom / 2f + 4f,
            footerPaint
        )
    }

    /** 在指定文字行内绘制命中词背景并加重绘文字颜色。 */
    private fun drawHighlight(
        canvas: Canvas,
        line: com.tangjx.ebook.reader.paging.TextLine,
        startX: Float,
        fontSize: Float,
        range: IntRange
    ) {
        val from = maxOf(0, range.first - line.startOffset)
        val to = minOf(line.text.length, range.last - line.startOffset)
        if (from >= to) return
        val prefix = line.text.substring(0, from)
        val target = line.text.substring(from, to)
        val left = startX + textPaint.measureText(prefix)
        val right = left + textPaint.measureText(target)
        highlightRect.set(left, line.baseline - fontSize, right, line.baseline + fontSize * 0.22f)
        val savedColor = textPaint.color
        canvas.drawRect(highlightRect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (palette.isDark) Color.argb(90, 217, 154, 59) else Color.argb(110, 217, 154, 59)
        })
        textPaint.color = if (palette.isDark) Color.parseColor("#F2C879") else Color.parseColor("#8A4B12")
        canvas.drawText(target, left, line.baseline, textPaint)
        textPaint.color = savedColor
    }

    /** 横向位移显著且主导时判定为滑动翻页，否则按点击位置三分屏处理。 */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }

            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (kotlin.math.abs(dx) > 60 && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.4f) {
                    val zone = if (dx < 0) TapZone.NEXT else TapZone.PREV
                    onSwipe(zone)
                } else {
                    val zone = when {
                        event.x < width / 3f -> TapZone.PREV
                        event.x > width * 2f / 3f -> TapZone.NEXT
                        else -> TapZone.CENTER
                    }
                    onTap(zone)
                }
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()
}
