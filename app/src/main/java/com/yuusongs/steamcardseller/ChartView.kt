package com.yuusongs.steamcardseller

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Steam 风格价格走势图。
 *
 * 配色与结构依照 Steam 官方市场页（Recharts 实现）：
 * - 价格折线 `--color-green-7`，线宽 1.5；
 * - 折线下方渐变填充 green-7，由 50% 透明度渐至 0；
 * - 成交量柱 `--color-blue-9`，同样带渐变；
 * - 左轴价格用绿、右轴数量用蓝，与折线柱体呼应；
 * - 跟随手指的竖向参考线为白色 30% 透明度，官方即 `#FFFFFF` fillOpacity .3。
 *
 * 悬停气泡的文案按 Steam 的顺序：时间 / 售价 / 已售件数。
 */
class ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<PricePoint> = emptyList()
    private var selectedIndex = -1

    /** 时间格式化：周/月精确到小时，年/总览到日期。由外部按档位注入。 */
    private var dateFormatter: (String) -> String = { parseSteamDate(it).dateOnly }

    private val priceColor = 0xFF4A7D12.toInt()
    private val priceColorBright = 0xFF82B461.toInt()
    private val volumeColor = 0xFF3D7EBF.toInt()
    private val volumeColorBright = 0xFF6FA8DC.toInt()

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = priceColorBright
        style = Paint.Style.STROKE
        strokeWidth = 1.5f.dp
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x1FFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8B92A3.toInt()
        textSize = 9f.sp
    }
    private val axisPricePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = priceColorBright
        textSize = 9f.sp
        textAlign = Paint.Align.LEFT
    }
    private val axisVolumePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = volumeColorBright
        textSize = 9f.sp
        textAlign = Paint.Align.RIGHT
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x4DFFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1f.dp
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = priceColorBright
        style = Paint.Style.FILL
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF262A35.toInt()
        style = Paint.Style.FILL
    }
    private val bubbleLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF5F7FA.toInt()
        textSize = 10f.sp
    }

    private val Float.dp: Float get() = this * resources.displayMetrics.density
    private val Float.sp: Float get() = this * resources.displayMetrics.scaledDensity

    fun setData(data: List<PricePoint>) {
        points = data
        selectedIndex = -1
        invalidate()
    }

    /** 切换时间档位时同步改变悬停时间格式。 */
    fun setDateFormatter(f: (String) -> String) {
        dateFormatter = f
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val padL = 46f.dp
                val usable = (width - padL - 10f.dp).coerceAtLeast(1f)
                val x = ((event.x - padL) / usable).coerceIn(0f, 1f)
                selectedIndex = (x * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                invalidate()
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (points.size < 2) {
            // 空数据不在这里写字：加载失败还是真的没有成交，
            // 由详情页统一判断并显示，避免两句话同时出现在同一块区域。
            return
        }

        val padL = 46f.dp
        val padR = 10f.dp
        val padT = 18f.dp
        val padB = 26f.dp
        val w = width - padL - padR
        val h = height - padT - padB

        var minP = Double.MAX_VALUE
        var maxP = -Double.MAX_VALUE
        var maxV = 1
        points.forEach {
            if (it.price < minP) minP = it.price
            if (it.price > maxP) maxP = it.price
            if (it.volume > maxV) maxV = it.volume
        }
        if (maxP - minP < 0.001) maxP = minP + 0.001

        // 横向网格
        for (i in 0..2) {
            val y = padT + h * i / 2f
            canvas.drawLine(padL, y, width - padR, y, gridPaint)
        }

        // 成交量柱：Steam 用 blue-9 竖向渐变，从实色过渡到半透明
        barPaint.shader = LinearGradient(
            0f, padT, 0f, padT + h,
            volumeColorBright, 0x333D7EBF, Shader.TileMode.CLAMP
        )
        val barW = w / points.size
        points.forEachIndexed { i, p ->
            val bh = (p.volume.toFloat() / maxV) * h * 0.55f
            val x = padL + i * barW
            canvas.drawRect(x, padT + h - bh, x + barW * 0.75f, padT + h, barPaint)
        }

        fun xOf(index: Int) = padL + index * (w / (points.size - 1))
        fun yOf(price: Double) = padT + h - ((price - minP) / (maxP - minP)).toFloat() * h

        // 价格线 + 渐变填充（green-7，50% → 0）
        val line = Path()
        val fill = Path()
        points.forEachIndexed { i, p ->
            val x = xOf(i)
            val y = yOf(p.price)
            if (i == 0) {
                line.moveTo(x, y)
                fill.moveTo(x, padT + h)
                fill.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                fill.lineTo(x, y)
            }
        }
        fill.lineTo(padL + w, padT + h)
        fill.close()
        fillPaint.shader = LinearGradient(
            0f, padT, 0f, padT + h,
            0x80_82B461.toInt(), 0x00_82B461.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(line, linePaint)

        // 左右轴：价格用绿字，数量用蓝字
        canvas.drawText(Currency.format(Math.round(maxP * 100)), 2f.dp, padT + 3f.sp, axisPricePaint)
        canvas.drawText(Currency.format(Math.round(minP * 100)), 2f.dp, padT + h + 3f.sp, axisPricePaint)
        canvas.drawText("$maxV", width - 2f.dp, padT, axisVolumePaint)

        // 首尾时间标注
        val firstLabel = dateFormatter(points.first().date)
        canvas.drawText(firstLabel, padL, height - 4f.dp, textPaint)
        val endLabel = dateFormatter(points.last().date)
        canvas.drawText(
            endLabel, width - padR - textPaint.measureText(endLabel), height - 4f.dp, textPaint
        )

        // 触摸准星与气泡
        if (selectedIndex in points.indices) {
            val p = points[selectedIndex]
            val x = xOf(selectedIndex)
            val y = yOf(p.price)
            canvas.drawLine(x, padT, x, padT + h, crossPaint)
            canvas.drawCircle(x, y, 3.5f.dp, dotPaint)

            // 气泡三行：时间 / 售价 / 已售件数，与 Steam 一致的顺序
            val l1 = dateFormatter(p.date)
            val l2 = Currency.format(Math.round(p.price * 100))
            val l3 = "已售 %d 件".format(p.volume)
            val tw = maxOf(
                bubbleLinePaint.measureText(l1),
                bubbleLinePaint.measureText(l2),
                bubbleLinePaint.measureText(l3)
            )
            val bubbleW = tw + 20f.dp
            val lineH = 13f.dp
            val bubbleH = lineH * 3 + 12f.dp
            val bx = x.coerceIn(padL + bubbleW / 2f, width - padR - bubbleW / 2f) - bubbleW / 2f
            val by = (y - bubbleH - 10f.dp).coerceAtLeast(0f)
            canvas.drawRoundRect(RectF(bx, by, bx + bubbleW, by + bubbleH), 6f.dp, 6f.dp, bubblePaint)
            val cx = bx + bubbleW / 2f
            bubbleLinePaint.textAlign = Paint.Align.CENTER
            canvas.drawText(l1, cx, by + 14f.dp, bubbleLinePaint)
            canvas.drawText(l2, cx, by + 14f.dp + lineH, bubbleLinePaint)
            canvas.drawText(l3, cx, by + 14f.dp + lineH * 2, bubbleLinePaint)
            bubbleLinePaint.textAlign = Paint.Align.LEFT
        }
    }
}
