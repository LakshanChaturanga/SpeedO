package com.speedo.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.*
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

class MainActivity : Activity(), LocationListener, SensorEventListener {
    private lateinit var lm: LocationManager
    private lateinit var prefs: SharedPreferences
    private val h = Handler(Looper.getMainLooper())
    private lateinit var root: LinearLayout
    private lateinit var gauge: GaugeView
    private lateinit var pathMap: PathMapView
    private lateinit var styleSeg: Seg
    private lateinit var title: TextView; private lateinit var status: TextView
    private lateinit var credit: TextView; private lateinit var gps: TextView; private lateinit var lapsTv: TextView; private lateinit var themeBtn: TextView
    private lateinit var soundBtn: TextView
    private lateinit var voiceBtn: TextView
    private lateinit var bStart: TextView; private lateinit var bLap: TextView; private lateinit var bFinish: TextView; private lateinit var bReset: TextView
    private val cells = ArrayList<Pair<TextView, TextView>>()
    private val segs = ArrayList<Seg>(); private val sec = ArrayList<TextView>()
    private var night = true; private var listening = false; private var accentNow = Tracker.GREEN

    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun bg() = if (night) Color.parseColor("#05070A") else Color.parseColor("#F2F4F7")
    private fun fg() = if (night) Color.WHITE else Color.parseColor("#0E1116")
    private fun dim() = if (night) Color.parseColor("#8A94A6") else Color.parseColor("#5B6573")
    private fun card() = if (night) Color.parseColor("#11151C") else Color.WHITE
    private fun rect(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun f(fmt: String, vararg a: Any): String = String.format(Locale.US, fmt, *a)

    inner class Seg(names: List<String>, var sel: Int, val guard: () -> Boolean, val onSel: (Int) -> Unit) {
        val row = LinearLayout(this@MainActivity)
        val tvs = names.mapIndexed { i, n ->
            TextView(this@MainActivity).apply {
                text = n; gravity = Gravity.CENTER; textSize = 13f; typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener { if (sel != i && guard()) { sel = i; onSel(i); style() } }
                row.addView(this, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }
        fun style() {
            tvs.forEachIndexed { i, t -> t.setTextColor(if (i == sel) Color.BLACK else dim()); t.background = rect(if (i == sel) accentNow else Color.TRANSPARENT, 20) }
            row.background = rect(card(), 22)
        }
    }

    private fun tv(s: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun btn(s: String, primary: Boolean) = tv(s, 15f, true).apply {
        gravity = Gravity.CENTER; setPadding(0, dp(15), 0, dp(15)); if (!primary) sec.add(this)
    }
    private fun cell(label: String): LinearLayout {
        val l = tv(label, 11f, true); val v = tv("--", 20f, true); cells.add(l to v)
        return LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)); addView(l); addView(v) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)   // screen never sleeps while app is open
        lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        prefs = getSharedPreferences("speedo", MODE_PRIVATE)
        night = prefs.getBoolean("night", true); Tracker.mode = prefs.getInt("mode", 0); SoundEngine.enabled = prefs.getBoolean("sfx", true); Tracker.voiceEnabled = prefs.getBoolean("voice", true); Tracker.initVoice(this)

        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; keepScreenOn = true; setPadding(dp(16), dp(36), dp(16), dp(16)) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        title = tv("SpeedO", 24f, true)
        soundBtn = tv("", 12f, true).apply {
            setPadding(dp(10), dp(9), dp(10), dp(9))
            setOnClickListener {
                SoundEngine.enabled = !SoundEngine.enabled
                prefs.edit().putBoolean("sfx", SoundEngine.enabled).apply()
                if (SoundEngine.enabled) SoundEngine.playClick()
                applyTheme()
            }
        }
        voiceBtn = tv("", 12f, true).apply {
            setPadding(dp(10), dp(9), dp(10), dp(9))
            setOnClickListener {
                SoundEngine.playClick()
                Tracker.voiceEnabled = !Tracker.voiceEnabled
                prefs.edit().putBoolean("voice", Tracker.voiceEnabled).apply()
                applyTheme()
            }
        }
        themeBtn = tv("", 12f, true).apply { setPadding(dp(10), dp(9), dp(10), dp(9)); setOnClickListener {
            SoundEngine.playClick(); night = !night; prefs.edit().putBoolean("night", night).apply(); applyTheme() } }
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(soundBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        top.addView(voiceBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        top.addView(themeBtn)
        root.addView(top)

        val locked = { if (Tracker.state == Tracker.St.IDLE) true else { Toast.makeText(this, "Reset first to switch mode", Toast.LENGTH_SHORT).show(); false } }
        val modeSeg = Seg(listOf("Runner", "Vehicle"), Tracker.mode, locked) { SoundEngine.playClick(); Tracker.mode = it; prefs.edit().putInt("mode", it).apply(); refresh() }
        styleSeg = Seg(listOf("Analog", "Digital"), prefs.getInt("style", 0), { true }) { SoundEngine.playClick(); prefs.edit().putInt("style", it).apply(); Tracker.digitalStyle = it == 1; refresh(); gauge.invalidate() }; Tracker.digitalStyle = styleSeg.sel == 1
        val viewSeg = Seg(listOf("Gauge", "Path Map"), 0, { true }) { idx -> SoundEngine.playClick(); gauge.visibility = if (idx == 0) View.VISIBLE else View.GONE; pathMap.visibility = if (idx == 1) View.VISIBLE else View.GONE; pathMap.invalidate() }
        segs += modeSeg; segs += styleSeg; segs += viewSeg
        val segRow = LinearLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        segRow.addView(modeSeg.row, LinearLayout.LayoutParams(0, -2, 1f)); segRow.addView(View(this), LinearLayout.LayoutParams(dp(10), 1))
        segRow.addView(styleSeg.row, LinearLayout.LayoutParams(0, -2, 1f)); root.addView(segRow); root.addView(viewSeg.row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        gauge = GaugeView(this); root.addView(gauge, LinearLayout.LayoutParams(-1, 0, 1f))
        pathMap = PathMapView(this).apply { visibility = View.GONE }; root.addView(pathMap, LinearLayout.LayoutParams(-1, 0, 1f))
        status = tv("", 30f, true).apply { gravity = Gravity.CENTER; letterSpacing = 0.12f }
        gps = tv("", 13f).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(4)); setOnClickListener {
            if (!hasPerm()) askPerm() else if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) } }
        root.addView(status, LinearLayout.LayoutParams(-1, -2)); root.addView(gps, LinearLayout.LayoutParams(-1, -2))

        for (names in listOf(listOf("MAX", "AVG", "DISTANCE"), listOf("TIME", "ALTITUDE", "CLIMB"))) {
            val r = LinearLayout(this).apply { setPadding(0, dp(4), 0, 0) }
            names.forEach { r.addView(cell(it), LinearLayout.LayoutParams(0, -2, 1f)) }; root.addView(r)
        }
        lapsTv = tv("", 12f).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(6)); minLines = 3; maxLines = 3 }
        root.addView(lapsTv)

        bStart = btn("START", true); bLap = btn("LAP", false); bFinish = btn("FINISH", false); bReset = btn("RESET", false)
        val br = LinearLayout(this)
        listOf(bStart to 1.6f, bLap to 1f, bFinish to 1f, bReset to 1f).forEach { (v, w) ->
            br.addView(v, LinearLayout.LayoutParams(0, -2, w).apply { setMargins(dp(3), 0, dp(3), 0) }) }
        root.addView(br)
        credit = tv("SpeedO  •  Created by Lakshan Chaturanga", 11f).apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0); alpha = 0.8f }
        root.addView(credit); setContentView(root)

        bStart.setOnClickListener {
            if (!hasPerm()) { askPerm(); return@setOnClickListener }
            when (Tracker.state) {
                Tracker.St.RUN -> { SoundEngine.playClick(); Tracker.pause() }
                Tracker.St.DONE -> { showSummary(); return@setOnClickListener }
                else -> {
                    if (Tracker.lastFix == 0L || SystemClock.elapsedRealtime() - Tracker.lastFix > 4000)
                        Toast.makeText(this, "No GPS lock yet – distance counts once GPS locks (go outside)", Toast.LENGTH_LONG).show()
                    SoundEngine.playStart(); Tracker.start()
                }
            }
            sync(); refresh()
        }
        bLap.setOnClickListener { SoundEngine.playClick(); Tracker.lap(); refresh() }
        bFinish.setOnClickListener {
            val was = Tracker.state
            SoundEngine.playFinish(); Tracker.finish(); sync(); refresh()
            if (was == Tracker.St.RUN || was == Tracker.St.PAUSE) showSummary()
        }
        bReset.setOnClickListener { SoundEngine.playClick(); Tracker.reset(); sync(); refresh() }
        applyTheme(); askPerm()
    }

    private fun applyTheme() {
        root.setBackgroundColor(bg()); window.statusBarColor = bg(); window.navigationBarColor = bg()
        var fl = 0
        if (!night) fl = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.decorView.systemUiVisibility = fl
        title.setTextColor(fg()); credit.setTextColor(dim()); lapsTv.setTextColor(dim())
        soundBtn.text = if (SoundEngine.enabled) "🔊 SOUND" else "🔇 OFF"; soundBtn.setTextColor(if (SoundEngine.enabled) fg() else dim()); soundBtn.background = rect(card(), 20)
        voiceBtn.text = if (Tracker.voiceEnabled) "🎙 VOICE" else "🎙 OFF"; voiceBtn.setTextColor(if (Tracker.voiceEnabled) fg() else dim()); voiceBtn.background = rect(card(), 20)
        themeBtn.text = if (night) "☾ NIGHT" else "☀ DAY"; themeBtn.setTextColor(fg()); themeBtn.background = rect(card(), 20)
        cells.forEach { it.first.setTextColor(dim()); it.second.setTextColor(fg()) }
        sec.forEach { it.setTextColor(fg()); it.background = rect(card(), 16) }
        gauge.night = night; pathMap.night = night; refresh()
    }

    private fun fmtT(ms: Long): String { val s = ms / 1000; return f("%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) }
    private fun fmtD(m: Double) = if (m < 1000) f("%.0f m", m) else f("%.2f km", m / 1000)
    private fun fmtA(a: Double) = if (a.isNaN()) "--" else f("%.0f m", a)
    private fun fmtPace(kmh: Double): String {
        if (kmh < 0.5) return "--"
        val s = (3600.0 / kmh).toInt()
        return f("%d:%02d /km", s / 60, s % 60)
    }

    private fun refresh() {
        val live = Tracker.liveKmh()
        val (label, col) = Tracker.statusFor(live); val st = Tracker.state
        if (col != accentNow) { accentNow = col }
        segs.forEach { it.style() }
        gauge.accent = col; gauge.target = live; gauge.digital = styleSeg.sel == 1
        gauge.maxScale = if (Tracker.mode == 0) 40f else 200f; gauge.step = if (Tracker.mode == 0) 5f else 20f
        gauge.decimals = Tracker.mode == 0; pathMap.mode = Tracker.mode; pathMap.finished = st == Tracker.St.DONE; pathMap.invalidate()
        status.text = label; status.setTextColor(col)

        val age = (SystemClock.elapsedRealtime() - Tracker.lastFix) / 1000
        var warn = true
        gps.text = when {
            !hasPerm() -> "⚠ Location not allowed – tap here"
            !lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> "⚠ GPS is OFF – tap here to turn on"
            Tracker.lastFix == 0L || age > 4 -> "Searching for GPS…  satellites ${Tracker.satsUsed}/${Tracker.satsSeen}  –  go outside, open sky"
            else -> { warn = false; f("GPS  ±%.0f m  •  %d satellites", Tracker.acc, Tracker.satsUsed) }
        }
        gps.setTextColor(if (warn) Tracker.ORANGE else dim())

        val v = arrayOf(f("%.1f", Tracker.maxKmh), f("%.1f", Tracker.avgKmh()), fmtD(Tracker.distM),
            fmtT(Tracker.elapsed()), fmtA(Tracker.alt), f("+%.0f m", Tracker.gain))
        cells.forEachIndexed { i, c -> c.second.text = v[i] }
        lapsTv.text = Tracker.laps.takeLast(3).reversed().joinToString("\n") {
            f("LAP %d   %s   %s   %.1f km/h", it.n, fmtT(it.ms), fmtD(it.m), if (it.ms > 0) it.m / (it.ms / 1000.0) * 3.6 else 0.0) }
        bStart.text = when (st) { Tracker.St.RUN -> "PAUSE"; Tracker.St.PAUSE -> "RESUME"; Tracker.St.DONE -> "SUMMARY"; else -> "START" }
        bStart.setTextColor(Color.BLACK); bStart.background = rect(col, 16)
        bStart.alpha = 1f
        bLap.alpha = if (st == Tracker.St.RUN) 1f else 0.35f
        bFinish.alpha = if (st == Tracker.St.RUN || st == Tracker.St.PAUSE) 1f else 0.35f
        bReset.alpha = if (st == Tracker.St.IDLE) 0.35f else 1f
    }

    // ───────────────────────── Finish summary (full screen, scrollable) ─────────────────────────
    private fun showSummary() {
        val t = Tracker
        val dlg = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(40), dp(16), dp(24)) }
        val sv = ScrollView(this).apply { setBackgroundColor(bg()); addView(col) }
        val runner = t.mode == 0
        val (topClass, topColor) = t.statusFor(t.maxKmh)

        fun tx(s: String, size: Float, color: Int, bold: Boolean = false, grav: Int = Gravity.START) =
            tv(s, size, bold).apply { setTextColor(color); gravity = grav }
        fun statCard(label: String, value: String, vColor: Int = fg(), size: Float = 20f) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = rect(card(), 14); setPadding(dp(14), dp(12), dp(14), dp(12))
            addView(tx(label, 11f, dim(), true)); addView(tx(value, size, vColor, true))
        }
        fun pairRow(a: View, b: View?) = LinearLayout(this).apply {
            setPadding(0, dp(5), 0, 0)
            addView(a, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, dp(5), 0) })
            if (b != null) addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(5), 0, 0, 0) })
        }
        fun section(s: String) = tx(s, 12f, dim(), true).apply { setPadding(dp(4), dp(20), 0, dp(6)); letterSpacing = 0.1f }
        fun tableRow(cs: List<String>, color: Int, bold: Boolean, w: List<Float>) = LinearLayout(this).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            cs.forEachIndexed { i, s -> addView(tx(s, 12.5f, color, bold, if (i == 0) Gravity.START else Gravity.END), LinearLayout.LayoutParams(0, -2, w[i])) }
        }
        fun table() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = rect(card(), 14); setPadding(0, dp(4), 0, dp(4)) }

        // Header
        val df = SimpleDateFormat("EEE d MMM yyyy,  HH:mm", Locale.getDefault()); val tf = SimpleDateFormat("HH:mm", Locale.getDefault())
        col.addView(tx("SESSION COMPLETE", 12f, topColor, true).apply { letterSpacing = 0.15f })
        col.addView(tx(if (runner) "Runner session" else "Vehicle journey", 26f, fg(), true))
        if (t.startWall > 0) col.addView(tx(df.format(Date(t.startWall)) + "  →  " + tf.format(Date(if (t.endWall > 0) t.endWall else System.currentTimeMillis())), 12.5f, dim()))

        // Hero: distance + time
        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = rect(card(), 18); setPadding(dp(16), dp(22), dp(16), dp(22)) }
        hero.addView(tx("TRAVELED DISTANCE", 11f, dim(), true, Gravity.CENTER))
        hero.addView(tx(fmtD(t.distM), 44f, topColor, true, Gravity.CENTER))
        hero.addView(tx("in " + fmtT(t.elapsed()), 16f, fg(), true, Gravity.CENTER))
        col.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        val sumMap = PathMapView(this).apply { this.night = this@MainActivity.night; this.mode = t.mode; this.finished = true }
        col.addView(sumMap, LinearLayout.LayoutParams(-1, dp(200)).apply { topMargin = dp(12) })
        col.addView(tx("Top speed class:  $topClass", 13f, topColor, true, Gravity.CENTER).apply { setPadding(0, dp(10), 0, 0) })

        if (t.distM < 10 && t.elapsed() > 10000)
            col.addView(tx("⚠ Almost no distance was recorded. GPS probably had no lock – wait for \"GPS ±… m\" to show (outdoors, open sky) before pressing START.",
                12.5f, Tracker.ORANGE, true).apply { setPadding(dp(4), dp(12), dp(4), 0) })

        // Time
        col.addView(section("TIME"))
        val stopped = (t.elapsed() - t.movingMs).coerceAtLeast(0L)
        col.addView(pairRow(statCard("TOTAL TIME", fmtT(t.elapsed())), statCard("MOVING TIME", fmtT(t.movingMs))))
        col.addView(pairRow(statCard("STOPPED TIME", fmtT(stopped)), statCard("LAPS", t.laps.size.toString())))

        // Speed
        col.addView(section("SPEED"))
        col.addView(pairRow(statCard("TOP SPEED", f("%.1f km/h", t.maxKmh), topColor), statCard("AVG SPEED (MOVING)", f("%.1f km/h", t.avgKmh()))))
        col.addView(pairRow(statCard("AVG SPEED (OVERALL)", f("%.1f km/h", t.avgOverallKmh())),
            if (runner) statCard("AVG PACE (MOVING)", fmtPace(t.avgKmh().toDouble())) else statCard("TOP SPEED (mph)", f("%.1f mph", t.maxKmh * 0.621371f))))
        if (runner) col.addView(pairRow(statCard("BEST PACE", fmtPace(t.maxKmh.toDouble())), statCard("TOP SPEED (m/s)", f("%.1f m/s", t.maxKmh / 3.6f))))

        // Altitude
        col.addView(section("ALTITUDE"))
        col.addView(pairRow(statCard("LOWEST", fmtA(t.minAlt)), statCard("HIGHEST", fmtA(t.maxAlt))))
        col.addView(pairRow(statCard("CLIMB  ▲", f("+%.0f m", t.gain), Tracker.GREEN), statCard("DESCENT  ▼", f("−%.0f m", t.loss), Tracker.ORANGE)))

        // Laps
        val laps = ArrayList(t.laps)
        if (laps.isNotEmpty()) {
            col.addView(section("LAPS"))
            val tb = table(); val w = listOf(0.6f, 1.2f, 1.2f, 1.2f, 1.1f)
            tb.addView(tableRow(listOf("LAP", "TIME", "DIST", "AVG km/h", "MAX"), dim(), true, w))
            val best = laps.minByOrNull { it.ms }
            laps.forEach {
                val avg = if (it.ms > 0) it.m / (it.ms / 1000.0) * 3.6 else 0.0
                val isBest = it === best && laps.size > 1
                tb.addView(tableRow(listOf((if (isBest) "★ " else "") + it.n, fmtT(it.ms), fmtD(it.m), f("%.1f", avg), f("%.1f", it.maxKmh)),
                    if (isBest) Tracker.GREEN else fg(), isBest, w))
            }
            col.addView(tb)
            if (laps.size > 1) col.addView(tx("★ = fastest lap (${fmtT(best!!.ms)})", 11.5f, dim()).apply { setPadding(dp(4), dp(6), 0, 0) })
        }

        // Kilometre splits
        val sp = t.splits.mapIndexed { i, e -> e - (if (i == 0) 0L else t.splits[i - 1]) }
        if (sp.isNotEmpty()) {
            col.addView(section("KILOMETRE SPLITS"))
            val tb = table(); val w = listOf(0.8f, 1.3f, 1.3f, 1.3f)
            tb.addView(tableRow(listOf("KM", "TIME", if (runner) "PACE" else "AVG", "km/h"), dim(), true, w))
            val fast = sp.minOrNull()
            sp.forEachIndexed { i, ms ->
                val kmhS = if (ms > 0) 3600000.0 / ms else 0.0
                val isFast = ms == fast && sp.size > 1
                tb.addView(tableRow(listOf((if (isFast) "★ " else "") + (i + 1), fmtT(ms), if (runner) fmtPace(kmhS) else f("%.1f", kmhS), f("%.1f", kmhS)),
                    if (isFast) Tracker.GREEN else fg(), isFast, w))
            }
            col.addView(tb)
        }

        // Buttons
        val bar = LinearLayout(this).apply { setPadding(0, dp(24), 0, 0) }
        val share = tx("SHARE", 15f, Color.BLACK, true, Gravity.CENTER).apply { setPadding(0, dp(15), 0, dp(15)); background = rect(topColor, 16) }
        val close = tx("CLOSE", 15f, fg(), true, Gravity.CENTER).apply { setPadding(0, dp(15), 0, dp(15)); background = rect(card(), 16) }
        bar.addView(share, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, dp(6), 0) })
        bar.addView(close, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(6), 0, 0, 0) })
        col.addView(bar)
        col.addView(tx("SpeedO  •  Created by Lakshan Chaturanga", 11f, dim(), false, Gravity.CENTER).apply { setPadding(0, dp(16), 0, 0) })

        share.setOnClickListener {
            val i = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, summaryText()) }
            startActivity(Intent.createChooser(i, "Share session"))
        }
        close.setOnClickListener { dlg.dismiss() }
        dlg.setContentView(sv)
        dlg.show()
        dlg.window?.setLayout(-1, -1)
        dlg.window?.statusBarColor = bg(); dlg.window?.navigationBarColor = bg()
    }

    private fun summaryText(): String {
        val t = Tracker; val runner = t.mode == 0
        val sb = StringBuilder()
        sb.append(if (runner) "SpeedO – Runner session\n" else "SpeedO – Vehicle journey\n")
        sb.append("Distance: ${fmtD(t.distM)}\nTotal time: ${fmtT(t.elapsed())}\nMoving time: ${fmtT(t.movingMs)}\n")
        sb.append(f("Top speed: %.1f km/h\nAverage (moving): %.1f km/h\nAverage (overall): %.1f km/h\n", t.maxKmh, t.avgKmh(), t.avgOverallKmh()))
        if (runner) sb.append("Average pace: ${fmtPace(t.avgKmh().toDouble())}\n")
        sb.append("Altitude: ${fmtA(t.minAlt)} – ${fmtA(t.maxAlt)}  (climb ${f("%.0f", t.gain)} m, descent ${f("%.0f", t.loss)} m)\n")
        t.laps.forEach { sb.append(f("Lap %d: %s  %s  max %.1f km/h\n", it.n, fmtT(it.ms), fmtD(it.m), it.maxKmh)) }
        return sb.toString()
    }

    // ───────────────────────── Permissions & GPS ─────────────────────────
    private fun hasPerm() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun askPerm() {
        if (hasPerm()) return
        val p = arrayListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS)
        requestPermissions(p.toTypedArray(), 1)
    }
    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        sync()
        if (!hasPerm()) {
            Toast.makeText(this, "Allow Location → choose PRECISE, then come back", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + packageName)))
        }
    }

    // Service owns GPS while recording (works with screen off); activity owns it otherwise (live speed preview).
    private fun sync() {
        val rec = Tracker.state == Tracker.St.RUN || Tracker.state == Tracker.St.PAUSE
        val si = Intent(this, SpeedService::class.java)
        if (rec) {
            var ok = Tracker.svcRunning
            if (!ok) {
                try { startForegroundService(si); ok = true }
                catch (e: Exception) { Toast.makeText(this, "Background tracking unavailable – keep the screen on", Toast.LENGTH_LONG).show() }
            }
            if (ok) stopListening() else startListening()
        } else {
            stopService(si)
            startListening()
        }
    }

    @SuppressLint("MissingPermission")
    private fun startListening() {
        if (!hasPerm() || listening) return
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, this)
            listening = true
        } catch (e: Exception) { return }
        try { lm.registerGnssStatusCallback(Tracker.gnssCb, h) } catch (e: Exception) { }
        val sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sm.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }
    private fun stopListening() {
        if (!listening) return
        lm.removeUpdates(this)
        try { lm.unregisterGnssStatusCallback(Tracker.gnssCb) } catch (e: Exception) { }
        (getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(this)
        listening = false
    }

    override fun onResume() { super.onResume(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    override fun onStart() { super.onStart(); window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); sync(); h.post(ticker) }
    override fun onStop() { super.onStop(); stopListening(); h.removeCallbacks(ticker) }
    private val ticker = object : Runnable { override fun run() { refresh(); h.postDelayed(this, 150) } }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_PRESSURE -> Tracker.onPressure(e.values[0])
            Sensor.TYPE_GYROSCOPE -> Tracker.onGyro(e.values[2], e.timestamp)
            Sensor.TYPE_LINEAR_ACCELERATION -> Tracker.onLinearAccel(sqrt(e.values[0]*e.values[0] + e.values[1]*e.values[1] + e.values[2]*e.values[2]))
        }
    }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onLocationChanged(l: Location) { Tracker.onLocation(l) }
    override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) {}
}
