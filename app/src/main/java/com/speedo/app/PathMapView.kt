package com.speedo.app

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

class PathMapView(c: Context) : View(c) {
    var night = true
    var mode = 0
    var finished = false
    var headingDeg: Float? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(cv: Canvas) {
        val pts = ArrayList(Tracker.routePoints)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val bg = if (night) Color.parseColor("#090C11") else Color.parseColor("#F8FAFC")
        val grid = if (night) Color.argb(22, 148, 163, 184) else Color.argb(20, 15, 23, 42)
        val fg = if (night) Color.WHITE else Color.parseColor("#0E1116")
        val dim = if (night) Color.parseColor("#8A94A6") else Color.parseColor("#5B6573")

        cv.drawColor(bg)

        var minX = -15.0; var maxX = 15.0; var minY = -15.0; var maxY = 15.0
        if (pts.isNotEmpty()) {
            minX = pts[0].x; maxX = pts[0].x; minY = pts[0].y; maxY = pts[0].y
            for (pt in pts) {
                if (pt.x < minX) minX = pt.x
                if (pt.x > maxX) maxX = pt.x
                if (pt.y < minY) minY = pt.y
                if (pt.y > maxY) maxY = pt.y
            }
        }
        val spanX = max(24.0, maxX - minX)
        val spanY = max(24.0, maxY - minY)
        val pad = 36f * resources.displayMetrics.density
        val scale = min((w - pad * 2) / spanX, (h - pad * 2) / spanY).toFloat().coerceIn(0.02f, 20f)
        val cxM = (minX + maxX) / 2.0
        val cyM = (minY + maxY) / 2.0

        fun sx(x: Double) = (w / 2f + (x - cxM) * scale).toFloat()
        fun sy(y: Double) = (h / 2f - (y - cyM) * scale).toFloat()

        // Metric grid
        p.style = Paint.Style.STROKE
        p.strokeWidth = 2f
        p.color = grid
        val stepPx = 48f * resources.displayMetrics.density
        var gx = (w / 2f) % stepPx
        while (gx < w) { cv.drawLine(gx, 0f, gx, h, p); gx += stepPx }
        var gy = (h / 2f) % stepPx
        while (gy < h) { cv.drawLine(0f, gy, w, gy, p); gy += stepPx }

        if (pts.size >= 2) {
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            for (i in 1 until pts.size) {
                val (_, col) = Tracker.statusFor(pts[i].kmh)
                p.color = Color.argb(60, Color.red(col), Color.green(col), Color.blue(col))
                p.strokeWidth = 16f
                cv.drawLine(sx(pts[i - 1].x), sy(pts[i - 1].y), sx(pts[i].x), sy(pts[i].y), p)
                p.color = col
                p.strokeWidth = 7f
                cv.drawLine(sx(pts[i - 1].x), sy(pts[i - 1].y), sx(pts[i].x), sy(pts[i].y), p)
            }
        }

        if (pts.isNotEmpty()) {
            val s0 = pts.first()
            p.style = Paint.Style.FILL
            p.color = Tracker.GREEN
            cv.drawCircle(sx(s0.x), sy(s0.y), 12f, p)

            for (pt in pts) {
                if (pt.lapMarker != null) {
                    p.color = Color.parseColor("#38BDF8")
                    cv.drawCircle(sx(pt.x), sy(pt.y), 9f, p)
                }
            }

            val last = pts.last()
            val ex = sx(last.x)
            val ey = sy(last.y)
            val (_, endCol) = if (finished) "FINISH" to Tracker.RED else Tracker.statusFor(last.kmh)
            p.color = endCol
            cv.drawCircle(ex, ey, 14f, p)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 4f
            p.color = fg
            cv.drawCircle(ex, ey, 14f, p)
        } else {
            p.style = Paint.Style.FILL
            p.color = dim
            p.textAlign = Paint.Align.CENTER
            p.textSize = 13f * resources.displayMetrics.density
            cv.drawText("Press START outdoors to map GPS + Gyro path", w / 2f, h / 2f, p)
        }

        p.style = Paint.Style.FILL
        p.color = dim
        p.textAlign = Paint.Align.RIGHT
        p.textSize = 11f * resources.displayMetrics.density
        cv.drawText("N ▲", w - 20f, 36f, p)
    }
}
