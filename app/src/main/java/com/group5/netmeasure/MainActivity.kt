package com.group5.netmeasure

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private val locations = listOf(
        "P1" to "Central Court",
        "P2" to "Goda Uda Canteen",
        "P3" to "Department Entrance",
        "P4" to "Indoor Corridor",
        "P5" to "FYP lab / Seminar Room"
    )
    private val conditions = listOf("WIFI", "MOBILE")
    private val windows = listOf("MORNING", "LUNCH", "PILOT")

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var rec: Recorder
    private lateinit var monitor: Monitor

    @Volatile private var selLoc = 0
    @Volatile private var selCond = 0
    @Volatile private var selRun = 0
    @Volatile private var selWin = 0

    private lateinit var serverInput: EditText
    private lateinit var locName: TextView
    private lateinit var liveView: TextView
    private lateinit var statusLine: TextView
    private lateinit var resultView: TextView
    private lateinit var historyView: TextView
    private lateinit var startBtn: TextView
    private lateinit var rowsView: TextView
    private val history = ArrayList<String>()
    @Volatile private var running = false

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        System.setProperty("http.keepAlive", "false")          // fresh connection per request
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)  // app stays open with the screen on
        if (Build.VERSION.SDK_INT >= 26) {
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }

        store = Store(this)
        rec = Recorder(store)
        monitor = Monitor(this) { msg ->
            try { rec.add("EVENT", currentCfg(""), note = msg) } catch (e: Exception) { }
        }

        selWin = defaultWindow()
        buildUi()
        requestPhonePermissionIfNeeded()
        monitor.start()
        ui.post(tick)
    }

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        monitor.stop()
        super.onDestroy()
    }

    private val tick = object : Runnable {
        override fun run() {
            refreshLive()
            ui.postDelayed(this, 1000L)
        }
    }

    private fun requestPhonePermissionIfNeeded() {
        // Only Android 11+ phones need READ_PHONE_STATE to read the cellular technology name.
        // Huawei GR5 (Android 7) and the Wi-Fi-only Xiaomi Pad 6 never see a prompt.
        if (Build.VERSION.SDK_INT >= 30 && Build.VERSION.SDK_INT >= 23 && packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) &&
            checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.READ_PHONE_STATE), 7)
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun shape(fill: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(fill)
        g.setStroke(dp(2), Color.BLACK)
        return g
    }

    private fun styleButton(t: TextView, on: Boolean, enabled: Boolean = true) {
        t.background = shape(if (on) Color.BLACK else Color.WHITE)
        t.setTextColor(if (on) Color.WHITE else Color.BLACK)
        t.alpha = if (enabled) 1f else 0.3f
    }

    private fun makeButton(label: String, sizeSp: Float = 14f): TextView {
        val t = TextView(this)
        t.text = label
        t.gravity = Gravity.CENTER
        t.textSize = sizeSp
        t.typeface = Typeface.DEFAULT_BOLD
        t.setPadding(dp(8), dp(14), dp(8), dp(14))
        t.isClickable = true
        styleButton(t, false)
        return t
    }

    private fun label(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 11f
        t.typeface = Typeface.DEFAULT_BOLD
        t.letterSpacing = 0.15f
        t.setTextColor(Color.BLACK)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(22)
        lp.bottomMargin = dp(8)
        t.layoutParams = lp
        return t
    }

    private fun mono(sizeSp: Float): TextView {
        val t = TextView(this)
        t.typeface = Typeface.MONOSPACE
        t.textSize = sizeSp
        t.setTextColor(Color.BLACK)
        return t
    }

    private fun divider(): View {
        val v = View(this)
        v.setBackgroundColor(Color.BLACK)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        lp.topMargin = dp(16)
        v.layoutParams = lp
        return v
    }

    /** Row of mutually exclusive black/white buttons. */
    private inner class Toggle(labels: List<String>, initial: Int, private val onChange: (Int) -> Unit) {
        val row = LinearLayout(this@MainActivity)
        private val cells = ArrayList<TextView>()
        private val disabled = HashSet<Int>()
        var selected = initial
            private set

        init {
            row.orientation = LinearLayout.HORIZONTAL
            labels.forEachIndexed { i, l ->
                val b = makeButton(l)
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (i > 0) lp.leftMargin = dp(6)
                b.layoutParams = lp
                b.setOnClickListener {
                    if (!disabled.contains(i) && !running) select(i)
                }
                cells.add(b)
                row.addView(b)
            }
            refresh()
        }

        fun select(i: Int) {
            selected = i
            refresh()
            onChange(i)
        }

        fun disable(i: Int) {
            disabled.add(i)
            refresh()
        }

        private fun refresh() {
            cells.forEachIndexed { i, c -> styleButton(c, i == selected, !disabled.contains(i)) }
        }
    }

    private fun defaultWindow(): Int {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return if (h < 11) 0 else if (h < 15) 1 else 2
    }

    private fun currentCfg(sessionId: String) = SessionCfg(
        windows[selWin], selRun + 1, sessionId, locations[selLoc].first, conditions[selCond]
    )

    // ---------------------------------------------------------------- UI

    private fun buildUi() {
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Color.WHITE)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(20), dp(24), dp(20), dp(32))
        scroll.addView(col)

        val title = TextView(this)
        title.text = "NetMeasure"
        title.textSize = 28f
        title.typeface = Typeface.DEFAULT_BOLD
        title.setTextColor(Color.BLACK)
        col.addView(title)

        val sub = mono(12f)
        sub.text = rec.device + "\nAndroid " + rec.androidVersion
        col.addView(sub)
        col.addView(divider())

        // server
        col.addView(label("SERVER (HTTPS)"))
        serverInput = EditText(this)
        serverInput.setSingleLine(true)
        serverInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        serverInput.hint = "https://your-server.example.com"
        serverInput.setHintTextColor(0x66000000)
        serverInput.setTextColor(Color.BLACK)
        serverInput.textSize = 14f
        serverInput.typeface = Typeface.MONOSPACE
        serverInput.background = shape(Color.WHITE)
        serverInput.setPadding(dp(12), dp(12), dp(12), dp(12))
        serverInput.setText(getSharedPreferences("nm", MODE_PRIVATE).getString("server", ""))
        col.addView(serverInput)

        // location
        col.addView(label("LOCATION"))
        val locToggle = Toggle(locations.map { it.first }, 0) { i ->
            selLoc = i
            locName.text = locations[i].second
        }
        col.addView(locToggle.row)
        locName = mono(13f)
        locName.text = locations[0].second
        locName.setPadding(0, dp(8), 0, 0)
        col.addView(locName)

        // condition
        col.addView(label("CONDITION"))
        val condToggle = Toggle(listOf("Wi-Fi", "Mobile data"), 0) { i -> selCond = i }
        if (!monitor.hasTelephony) condToggle.disable(1)   // Xiaomi Pad 6 has no cellular
        col.addView(condToggle.row)

        // run
        col.addView(label("RUN (DAY)"))
        col.addView(Toggle(listOf("1", "2", "3"), 0) { i -> selRun = i }.row)

        // window
        col.addView(label("TIME WINDOW"))
        col.addView(Toggle(listOf("Morning", "Lunch", "Pilot"), selWin) { i -> selWin = i }.row)

        col.addView(divider())

        // live
        col.addView(label("LIVE"))
        liveView = mono(13f)
        col.addView(liveView)

        // start
        startBtn = makeButton("START", 20f)
        styleButton(startBtn, true)
        startBtn.setPadding(dp(8), dp(20), dp(8), dp(20))
        val slp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        slp.topMargin = dp(20)
        startBtn.layoutParams = slp
        startBtn.setOnClickListener { startSession() }
        col.addView(startBtn)

        statusLine = mono(13f)
        statusLine.setPadding(0, dp(8), 0, 0)
        col.addView(statusLine)

        // results
        col.addView(label("LAST SESSION"))
        resultView = mono(13f)
        resultView.text = "No session yet."
        col.addView(resultView)

        col.addView(label("THIS RUN OF THE APP"))
        historyView = mono(11f)
        historyView.text = "-"
        col.addView(historyView)

        col.addView(divider())

        // data
        col.addView(label("DATA"))
        rowsView = mono(13f)
        col.addView(rowsView)

        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        val alp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        alp.topMargin = dp(10)
        actions.layoutParams = alp
        val exportBtn = makeButton("EXPORT CSV")
        exportBtn.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        exportBtn.setOnClickListener { exportCsv() }
        val clearBtn = makeButton("CLEAR")
        val clp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        clp.leftMargin = dp(6)
        clearBtn.layoutParams = clp
        clearBtn.setOnClickListener { confirmClear() }
        actions.addView(exportBtn)
        actions.addView(clearBtn)
        col.addView(actions)

        setContentView(scroll)
        refreshLive()
    }

    private fun refreshLive() {
        val intended = conditions[selCond]
        val c = monitor.activeConn()
        val s = monitor.signal()
        val match = c.type == intended && !c.vpn
        val sb = StringBuilder()
        sb.append("connection  ").append(c.type).append(if (c.vpn) "+VPN" else "")
            .append(if (c.type != "NONE" && !c.validated) " (unvalidated)" else "").append("\n")
        sb.append("intended    ").append(intended).append("  ").append(if (match) "OK" else "MISMATCH").append("\n")
        sb.append("wifi        ")
            .append(if (s.wifiRssi == null) "-" else s.wifiRssi.toString() + " dBm")
            .append(if (s.wifiFreq == null) "" else "  " + s.wifiFreq + " MHz")
            .append(if (s.wifiLink == null) "" else "  " + s.wifiLink + " Mbps link")
            .append("\n")
        sb.append("cell        ")
            .append(if (s.cellLevel == null) "-" else "level " + s.cellLevel + "/4")
            .append("  ").append(s.cellTech)
        if (!match) {
            sb.append("\n\n")
            sb.append(
                when {
                    c.vpn -> "-> turn the VPN off"
                    c.type == "NONE" -> "-> no active connection"
                    intended == "WIFI" && c.type == "MOBILE" -> "-> connect Wi-Fi / turn mobile data off"
                    intended == "MOBILE" && c.type == "WIFI" -> "-> turn Wi-Fi off"
                    else -> "-> active connection is not " + intended
                }
            )
        }
        liveView.text = sb.toString()
        rowsView.text = store.count().toString() + " rows saved on this device"
    }

    // ---------------------------------------------------------------- session

    private fun normalizeUrl(raw: String): String? {
        var s = raw.trim().trimEnd('/')
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "https://" + s
        return if (s.startsWith("https://")) s else null
    }

    private fun setRunningUi(on: Boolean) {
        startBtn.text = if (on) "RUNNING..." else "START"
        startBtn.alpha = if (on) 0.5f else 1f
    }

    private fun startSession() {
        if (running) return
        val base = normalizeUrl(serverInput.text.toString())
        if (base == null) {
            toast("Enter the server address (https://...)")
            return
        }
        getSharedPreferences("nm", MODE_PRIVATE).edit().putString("server", base).apply()
        running = true
        setRunningUi(true)
        resultView.text = "..."
        val cfg = currentCfg(java.lang.Long.toString(System.currentTimeMillis(), 36))
        Thread {
            val out: SessionOut = try {
                SessionRunner(monitor, rec, base, cfg) { p -> ui.post { statusLine.text = p } }.run()
            } catch (e: Exception) {
                SessionOut("Session failed: " + e.javaClass.simpleName + " " + (e.message ?: ""), "failed")
            }
            ui.post {
                resultView.text = out.detail
                val t = SimpleDateFormat("HH:mm", Locale.US).format(Date())
                history.add(0, t + "  " + out.oneLine)
                if (history.size > 12) history.removeAt(history.size - 1)
                historyView.text = history.joinToString("\n")
                statusLine.text = ""
                running = false
                setRunningUi(false)
                refreshLive()
            }
        }.start()
    }

    // ---------------------------------------------------------------- data

    private fun exportCsv() {
        val name = "netmeasure_" + rec.device.replace(Regex("[^A-Za-z0-9]+"), "_") + "_" +
            SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".csv"
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "text/csv"
        i.putExtra(Intent.EXTRA_TITLE, name)
        startActivityForResult(i, 42)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == 42 && resultCode == RESULT_OK && uri != null) {
            try {
                val os = contentResolver.openOutputStream(uri)
                if (os != null) {
                    os.use { it.write(store.readAll()) }
                    toast("Exported " + store.count() + " rows")
                } else {
                    toast("Export failed")
                }
            } catch (e: Exception) {
                toast("Export failed: " + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun confirmClear() {
        if (running) return
        AlertDialog.Builder(this)
            .setTitle("Clear all data?")
            .setMessage("This deletes " + store.count() + " saved rows. Export first.")
            .setPositiveButton("Clear") { _, _ ->
                store.clear()
                history.clear()
                historyView.text = "-"
                resultView.text = "No session yet."
                refreshLive()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}
