package com.superglobalpeq.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import android.view.View
import com.superglobalpeq.app.dsp.FrequencyResponseCalculator
import com.superglobalpeq.app.dsp.FrequencyResponseCurves
import com.superglobalpeq.app.dsp.PlaybackGain
import com.superglobalpeq.app.model.EqPreset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max

/** The change PhoneEQ makes to each ear, preamp included. Left is a solid red line and right a dashed blue one, both in the text color in Mono. */
@SuppressLint("ViewConstructor")
internal class EqCurveView(context: Context, private val colors: PhoneAppearance) : View(context) {
    private var curves: FrequencyResponseCurves? = null
    private var extraDb = 0.0
    private var range = 15
    var separateEars = false
        private set

    private fun px(dp: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = colors.hint
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    }
    private val grid = Paint().apply { color = colors.grid; strokeWidth = px(1f) }
    private val zero = Paint().apply { color = colors.muted; strokeWidth = px(1f) }
    private fun stroke(value: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = value
        style = Paint.Style.STROKE
        strokeWidth = px(2.5f)
        strokeJoin = Paint.Join.ROUND
    }
    private val both = stroke(colors.ink)
    private val left = stroke(colors.left)
    private val right = stroke(colors.right).apply { pathEffect = DashPathEffect(floatArrayOf(px(7f), px(5f)), 0f) }
    private val path = Path()

    fun show(preset: EqPreset) {
        val next = FrequencyResponseCalculator.calculate(preset)
        extraDb = PlaybackGain.forPlayback(preset).protectionDb
        curves = next
        val points = next.frequenciesHz.indices
        separateEars = points.any { abs(next.totalLeftDb[it] - next.totalRightDb[it]) > .05f }
        // A steep filter can fall without limit. Its floor does not need to be on the graph.
        val largest = points.maxOf { max(abs(next.totalLeftDb[it] + extraDb), abs(next.totalRightDb[it] + extraDb)) }
        range = (ceil(largest / 5) * 5).toInt().coerceIn(10, 30)
        contentDescription = describe(next)
        invalidate()
    }

    private fun describe(curves: FrequencyResponseCurves): String {
        fun at(hz: Float, values: FloatArray): String {
            val index = curves.frequenciesHz.indices.minBy { abs(curves.frequenciesHz[it] - hz) }
            return PresetText.db(values[index] + extraDb)
        }
        val points = listOf(50f to "50 Hz", 200f to "200 Hz", 1000f to "1 kHz", 3000f to "3 kHz", 10000f to "10 kHz")
        return "EQ graph, preamp included. " + points.joinToString(". ") { (hz, name) ->
            if (separateEars) "$name, left ${at(hz, curves.totalLeftDb)}, right ${at(hz, curves.totalRightDb)}"
            else "$name, ${at(hz, curves.totalLeftDb)}"
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(width, resolveSize((width * .5f).coerceIn(px(140f), px(240f)).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val shown = curves ?: return
        val line = text.fontSpacing
        val start = text.measureText("−30") + px(8f)
        val end = width - px(4f)
        val top = line / 2
        val bottom = height - line - px(4f)
        fun x(hz: Float) = start + (end - start) * (log10(hz / 20f) / 3f)
        fun y(db: Double) = (top + (bottom - top) * (range - db) / (2.0 * range)).toFloat()

        text.textAlign = Paint.Align.RIGHT
        val step = if (range > 15) 10 else 5
        for (db in -(range / step) * step..range step step) {
            canvas.drawLine(start, y(db.toDouble()), end, y(db.toDouble()), if (db == 0) zero else grid)
            canvas.drawText(if (db < 0) "−${-db}" else "$db", start - px(6f), y(db.toDouble()) + text.textSize * .35f, text)
        }
        var free = 0f
        for ((hz, name) in listOf(20f to "20 Hz", 100f to "100", 500f to "500", 2000f to "2k", 10000f to "10k", 20000f to "20k")) {
            canvas.drawLine(x(hz), top, x(hz), bottom, grid)
            val half = text.measureText(name) / 2
            val center = x(hz).coerceIn(start + half, end - half)
            if (center - half < free) continue
            text.textAlign = Paint.Align.CENTER
            canvas.drawText(name, center, height - px(3f), text)
            free = center + half + px(6f)
        }
        canvas.save()
        canvas.clipRect(start, top - px(2f), end, bottom + px(2f))
        fun draw(values: FloatArray, paint: Paint) {
            path.rewind()
            for (i in values.indices) {
                val across = x(shown.frequenciesHz[i])
                val up = y((values[i] + extraDb).coerceIn(-range - 5.0, range + 5.0))
                if (i == 0) path.moveTo(across, up) else path.lineTo(across, up)
            }
            canvas.drawPath(path, paint)
        }
        draw(shown.totalLeftDb, if (separateEars) left else both)
        if (separateEars) draw(shown.totalRightDb, right)
        canvas.restore()
    }
}

/** Numbers as the website writes them, with a real minus sign and plain Hz. The exact value stays in the preset. */
internal object PresetText {
    fun db(value: Double, signed: Boolean = true): String {
        val text = String.format(Locale.US, "%.1f", abs(value))
        val zero = text.none { it in '1'..'9' }
        return (if (zero) "" else if (value < 0) "−" else if (signed) "+" else "") + text + " dB"
    }

    /** A value the listener or a file set: one decimal, or two when the second one matters. */
    fun setting(value: Double): String {
        val text = String.format(Locale.US, "%.2f", abs(value)).removeSuffix("0")
        return (if (text.none { it in '1'..'9' }) "" else if (value < 0) "−" else "+") + text + " dB"
    }

    private fun trimmed(value: Double, decimals: Int): String {
        val text = String.format(Locale.US, "%,.${decimals}f", value)
        return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    }

    fun hz(value: Double) = trimmed(value, 1) + " Hz"
    fun q(value: Double) = "Q " + trimmed(value, 2)
}
