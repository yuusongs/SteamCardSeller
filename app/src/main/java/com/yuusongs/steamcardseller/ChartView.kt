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

/** Steam 风格价格走势图：价格线 + 渐变填充 + 成交量柱 + 触摸十字准星 */
class ChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var points: List<PricePoint> = emptyList()
    private var selectedIndex = -1

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7ED957.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f.dp
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x3329A8F2
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x22262A35
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8B92A3.toInt()
        textSize = 9f.sp
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99FFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 1f.dp
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7ED957.toInt()
        style = Paint.Style.FILL
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF262A35.toInt()
        style = Paint.Style.FILL
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFF5F7FA.toInt()
        textSize = 9f.sp
        textAlign = Paint.Align.CENTER
    }

    private val Float.dp: Float get() = this * resources.displayMetrics.density
    private val Float.sp: Float get() = this * resources.displayMetrics.scaledDensity

    fun setData(data: List<PricePoint>) {
        points = data
        selectedIndex = -1
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val padL = 42f.dp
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
            canvas.drawText("暂无走势数据", 16f.dp, height / 2f, textPaint)
            return
        }

        val padL = 42f.dp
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

        // 成交量柱
        val barW = w / points.size
        points.forEachIndexed { i, p ->
            val bh = (p.volume.toFloat() / maxV) * h * 0.55f
            val x = padL + i * barW
            canvas.drawRect(x, padT + h - bh, x + barW * 0.75f, padT + h, barPaint)
        }

        fun xOf(index: Int) = padL + index * (w / (points.size - 1))
        fun yOf(price: Double) = padT + h - ((price - minP) / (maxP - minP)).toFloat() * h

        // 价格线 + 填充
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
            0x557ED957, 0x007ED957, Shader.TileMode.CLAMP
        )
        canvas.drawPath(fill, fillPaint)
        canvas.drawPath(line, linePaint)

        canvas.drawText("¥%.2f".format(maxP), 2f.dp, padT + 3f.sp, textPaint)
        canvas.drawText("¥%.2f".format(minP), 2f.dp, padT + h + 3f.sp, textPaint)
        canvas.drawText(points.first().date, padL, height - 4f.dp, textPaint)
        val end = points.last().date
        canvas.drawText(end, width - padR - textPaint.measureText(end), height - 4f.dp, textPaint)

        // 触摸准星与气泡
        if (selectedIndex in points.indices) {
            val p = points[selectedIndex]
            val x = xOf(selectedIndex)
            val y = yOf(p.price)
            canvas.drawLine(x, padT, x, padT + h, crossPaint)
            canvas.drawCircle(x, y, 3.5f.dp, dotPaint)
            canvas.drawCircle(x, y, 1.5f.dp, bubbleTextPaint)

            val label = "¥%.2f · %d件".format(p.price, p.volume)
            val tw = bubbleTextPaint.measureText(label)
            val bubbleW = tw + 12f.dp
            val bubbleH = 20f.dp
            val bx = x.coerceIn(padL + bubbleW / 2f, width - padR - bubbleW / 2f) - bubbleW / 2f
            val by = (y - bubbleH - 8f.dp).coerceAtLeast(0f)
            canvas.drawRoundRect(RectF(bx, by, bx + bubbleW, by + bubbleH), 5f.dp, 5f.dp, bubblePaint)
            canvas.drawText(label, bx + bubbleW / 2f, by + 13.5f.sp, bubbleTextPaint)
        }
    }
}
