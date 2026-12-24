package com.speedo.app

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.*
import android.view.View
import java.util.Locale
import kotlin.math.*

class GaugeView(c: Context) : View(c) {
    var maxScale = 40f; var step = 5f; var digital = false; var night = true; var decimals = true
    var target = 0f; var accent = Color.GREEN
    private var pos = 0f; private var vel = 0f; private var last = 0L; private var cur = Color.GREEN
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; textAlign = Paint.Align.CENTER }
    private val ev = ArgbEvaluator()

    override fun onDraw(cv: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceAtMost(0.05f); last = now
        // critically-damped spring: smooth needle with natural inertia, no jitter
        val k = 55f; val d = 2f * sqrt(k) * 0.97f
        vel += (k * (target - pos) - d * vel) * dt; pos = (pos + vel * dt).coerceIn(0f, maxScale * 1.03f)
        cur = ev.evaluate(min(1f, dt * 6f), cur, accent) as Int

        val fg = if (night) Color.WHITE else Color.parseColor("#0E1116")
        val dim = if (night) Color.parseColor("#8A94A6") else Color.parseColor("#5B6573")
        val track = if (night) Color.parseColor("#1A1F29") else Color.parseColor("#DDE2E9")
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) / 2f * 0.94f; val ra = r * 0.88f
        val sw = r * 0.085f
        val f = (pos / maxScale).coerceIn(0f, 1f)
        val rect = RectF(cx - ra, cy - ra, cx + ra, cy + ra)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = track
        cv.drawArc(rect, 135f, 270f, false, p)
        p.strokeWidth = sw * 2.2f; p.color = Color.argb(if (night) 45 else 25, Color.red(cur), Color.green(cur), Color.blue(cur))
        cv.drawArc(rect, 135f, 270f * f, false, p)
        p.strokeWidth = sw; p.color = cur
        cv.drawArc(rect, 135f, 270f * f, false, p)

        val txt = if (decimals) String.format(Locale.US, "%.1f", pos) else String.format(Locale.US, "%.0f", pos)
        p.style = Paint.Style.FILL
        if (!digital) {
            val n = (maxScale / step).roundToInt()
            p.textSize = r * 0.075f
            for (i in 0..n * 5) {
                val a = Math.toRadians(135.0 + 270.0 * i / (n * 5)); val major = i % 5 == 0
                val r1 = ra - sw * 0.9f; val r2 = r1 - r * (if (major) 0.07f else 0.035f)
                p.style = Paint.Style.STROKE; p.strokeWidth = if (major) r * 0.011f else r * 0.006f
                p.color = if (major) fg else dim
                cv.drawLine(cx + (r1 * cos(a)).toFloat(), cy + (r1 * sin(a)).toFloat(), cx + (r2 * cos(a)).toFloat(), cy + (r2 * sin(a)).toFloat(), p)
                if (major) {
                    p.style = Paint.Style.FILL; p.color = dim
                    val rt = r2 - r * 0.07f
                    cv.drawText((i / 5 * step).roundToInt().toString(), cx + (rt * cos(a)).toFloat(), cy + (rt * sin(a)).toFloat() + p.textSize * 0.35f, p)
                }
            }
            val a = Math.toRadians(135.0 + 270.0 * f); val len = ra * 0.78f
            p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.028f; p.color = cur
            cv.drawLine(cx - (r * 0.1f * cos(a)).toFloat(), cy - (r * 0.1f * sin(a)).toFloat(), cx + (len * cos(a)).toFloat(), cy + (len * sin(a)).toFloat(), p)
            p.style = Paint.Style.FILL; p.color = cur; cv.drawCircle(cx, cy, r * 0.06f, p)
            p.color = if (night) Color.BLACK else Color.WHITE; cv.drawCircle(cx, cy, r * 0.03f, p)
            p.color = fg; p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); p.textSize = r * 0.26f
            cv.drawText(txt, cx, cy + r * 0.52f, p)
            p.typeface = Typeface.DEFAULT; p.color = dim; p.textSize = r * 0.08f; cv.drawText("KM/H", cx, cy + r * 0.64f, p)
        } else {
            p.color = fg; p.typeface = Typeface.create("sans-serif", Typeface.BOLD_ITALIC); p.textSize = r * 0.66f
            cv.drawText(txt, cx, cy + r * 0.2f, p)
            p.typeface = Typeface.DEFAULT; p.color = cur; p.textSize = r * 0.11f; p.letterSpacing = 0.2f
            cv.drawText("KM/H", cx, cy + r * 0.42f, p); p.letterSpacing = 0f
            p.color = dim; p.textSize = r * 0.075f
            cv.drawText("0", cx - ra * 0.7f, cy + ra * 0.95f, p); cv.drawText(maxScale.roundToInt().toString(), cx + ra * 0.7f, cy + ra * 0.95f, p)
        }
        p.typeface = Typeface.DEFAULT
        postInvalidateOnAnimation()
    }
}
