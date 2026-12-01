package com.group5.netmeasure

import android.content.Context
import android.os.Build
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One CSV for everything. record_type = SIGNAL | PROBE | DOWNLOAD | EVENT. */
object Csv {
    val HEADER = listOf(
        "timestamp", "date", "window", "run", "session_id", "location", "device", "android_version",
        "intended_conn", "record_type", "seq", "conn_before", "conn_after", "conn_changed", "valid",
        "wifi_rssi_dbm", "wifi_freq_mhz", "wifi_link_mbps", "rssi_source", "cell_level", "cell_tech",
        "duration_ms", "bytes", "speed_mbps", "http_code", "outcome", "note"
    )

    private fun esc(v: Any?): String {
        val s = v?.toString() ?: ""
        val needsQuote = s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0
        return if (needsQuote) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    fun line(values: List<Any?>): String = values.joinToString(",") { esc(it) }
}

/** Append-only CSV file in app-private storage; every row is flushed immediately so a crash loses nothing. */
class Store(context: Context) {
    private val file = File(context.filesDir, "measurements.csv")
    private var rows = 0

    init {
        open()
    }

    @Synchronized
    private fun open() {
        if (!file.exists() || file.length() == 0L) {
            writeHeader()
        } else {
            val lines = file.useLines { seq -> seq.count() }
            rows = if (lines > 1) lines - 1 else 0
        }
    }

    private fun writeHeader() {
        file.writeText(Csv.line(Csv.HEADER) + "\n")
        rows = 0
    }

    @Synchronized
    fun append(values: List<Any?>) {
        FileWriter(file, true).use { it.write(Csv.line(values) + "\n") }
        rows++
    }

    @Synchronized
    fun count(): Int = rows

    @Synchronized
    fun clear() = writeHeader()

    @Synchronized
    fun readAll(): ByteArray = file.readBytes()
}

/** Builds rows with the fixed column order defined in [Csv.HEADER]. */
class Recorder(private val store: Store) {
    private val tsFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    val device: String = (Build.MANUFACTURER + " " + Build.MODEL).trim()
    val androidVersion: String = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"

    private fun flag(b: Boolean?): Any = when (b) {
        null -> ""
        true -> 1
        false -> 0
    }

    @Synchronized
    fun add(
        type: String,
        cfg: SessionCfg,
        seq: Int = 0,
        before: String = "",
        after: String = "",
        changed: Boolean? = null,
        valid: Boolean? = null,
        sig: Signal? = null,
        durationMs: Long? = null,
        bytes: Long? = null,
        speedMbps: Double? = null,
        http: Int? = null,
        outcome: String = "",
        note: String = ""
    ) {
        val now = Date()
        store.append(
            listOf(
                tsFmt.format(now), dateFmt.format(now), cfg.window, cfg.run, cfg.sessionId, cfg.location,
                device, androidVersion, cfg.intended, type, seq,
                before, after, flag(changed), flag(valid),
                sig?.wifiRssi, sig?.wifiFreq, sig?.wifiLink, sig?.rssiSource ?: "", sig?.cellLevel, sig?.cellTech ?: "",
                durationMs, bytes, speedMbps?.let { String.format(Locale.US, "%.3f", it) }, http, outcome, note
            )
        )
    }
}
