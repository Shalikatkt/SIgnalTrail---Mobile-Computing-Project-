package com.group5.netmeasure

import android.os.SystemClock
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.atomic.AtomicBoolean

data class SessionCfg(
    val window: String,      // MORNING | LUNCH | PILOT
    val run: Int,            // route repetition (day) 1..3
    val sessionId: String,
    val location: String,    // P1..P5
    val intended: String     // WIFI | MOBILE
)

class SessionOut(val detail: String, val oneLine: String)

/**
 * One session at one location under one condition:
 *  - signal sampled every 5 s (and once at the very start / end)
 *  - 3 small requests to /probe, then one 1 MiB download from /download
 *  - 15 s limit per request, caching off, compression off, a fresh connection for every request
 *  - connection type checked before and after each request; sessions whose connection changed are flagged valid=0
 */
class SessionRunner(
    private val monitor: Monitor,
    private val rec: Recorder,
    private val base: String,
    private val cfg: SessionCfg,
    private val progress: (String) -> Unit
) {
    companion object {
        const val TIMEOUT_MS = 15000L
        const val FILE_BYTES = 1048576L
    }

    private class Out(val ms: Long, val bytes: Long, val outcome: String, val valid: Boolean, val speed: Double?)

    private fun sample() {
        try {
            rec.add("SIGNAL", cfg, before = monitor.activeConn().type, sig = monitor.signal())
        } catch (e: Exception) {
            // never let logging kill a session
        }
    }

    fun run(): SessionOut {
        val watchdog = Timer(true)
        val sampler = Timer(true)
        val probes = ArrayList<Out>()
        var dl: Out? = null
        try {
            sampler.schedule(object : TimerTask() {
                override fun run() {
                    sample()
                }
            }, 0L, 5000L)
            for (i in 1..3) {
                progress("Probe " + i + " / 3")
                probes.add(request(watchdog, "PROBE", i, "/probe", -1L))
            }
            progress("Downloading 1 MiB")
            dl = request(watchdog, "DOWNLOAD", 1, "/download", FILE_BYTES)
        } finally {
            sampler.cancel()
            watchdog.cancel()
            sample()
        }

        val sb = StringBuilder()
        sb.append(cfg.location).append("  ").append(cfg.intended).append("  ").append(cfg.window)
            .append("  run ").append(cfg.run).append("\n\n")
        probes.forEachIndexed { idx, p ->
            sb.append("probe ").append(idx + 1).append("    ")
                .append(p.ms).append(" ms    ").append(p.outcome).append("\n")
        }
        val okProbes = probes.filter { it.outcome == "OK" }
        val mean = if (okProbes.isEmpty()) null else okProbes.map { it.ms }.average()
        sb.append("mean      ").append(if (mean == null) "-" else String.format(Locale.US, "%.1f ms", mean)).append("\n")
        val d = dl
        if (d != null) {
            sb.append("download  ").append(d.bytes).append(" B in ").append(d.ms).append(" ms    ")
                .append(if (d.speed == null) d.outcome else String.format(Locale.US, "%.2f Mbps", d.speed)).append("\n")
        }
        val allValid = probes.all { it.valid } && (d?.valid ?: false)
        sb.append("\nvalid     ").append(if (allValid) "YES" else "NO (connection mismatch/changed - kept separate)")

        val one = cfg.location + " " + cfg.intended + " R" + cfg.run + " " + cfg.window + "  " +
            (if (mean == null) "-" else String.format(Locale.US, "%.0f ms", mean)) + "  " +
            (if (d?.speed == null) (d?.outcome ?: "-") else String.format(Locale.US, "%.1f Mbps", d.speed)) +
            (if (allValid) "" else "  !")
        return SessionOut(sb.toString(), one)
    }

    private fun request(timer: Timer, type: String, seq: Int, path: String, expect: Long): Out {
        val before = monitor.activeConn()
        val changesBefore = monitor.changes
        val sig = monitor.signal()
        val timedOut = AtomicBoolean(false)
        var conn: HttpURLConnection? = null
        var task: TimerTask? = null
        var outcome = "OK"
        var http = -1
        var bytes = 0L
        var note = ""

        val t0 = SystemClock.elapsedRealtime()
        try {
            val url = URL(base + path + "?r=" + System.nanoTime())
            val c = url.openConnection() as HttpURLConnection
            conn = c
            c.useCaches = false
            c.instanceFollowRedirects = false
            c.connectTimeout = TIMEOUT_MS.toInt()
            c.readTimeout = TIMEOUT_MS.toInt()
            c.requestMethod = "GET"
            c.setRequestProperty("Accept-Encoding", "identity")   // no compression
            c.setRequestProperty("Cache-Control", "no-cache")
            c.setRequestProperty("Pragma", "no-cache")
            c.setRequestProperty("Connection", "close")           // new connection each time -> setup time included
            val t = object : TimerTask() {
                override fun run() {
                    timedOut.set(true)
                    try { c.disconnect() } catch (e: Exception) { }
                }
            }
            task = t
            timer.schedule(t, TIMEOUT_MS)

            http = c.responseCode
            val stream = if (http in 200..299) c.inputStream else c.errorStream
            if (stream != null) {
                val buf = ByteArray(16384)
                while (true) {
                    val n = stream.read(buf)
                    if (n < 0) break
                    bytes += n
                }
                stream.close()
            }
            if (http != 200) outcome = "HTTP_" + http
            else if (expect >= 0 && bytes != expect) outcome = "BYTES_MISMATCH"
        } catch (e: Exception) {
            outcome = if (timedOut.get() || e is SocketTimeoutException) "TIMEOUT" else "ERROR"
            note = e.javaClass.simpleName + ": " + (e.message ?: "")
        } finally {
            task?.cancel()
            try { conn?.disconnect() } catch (e: Exception) { }
        }
        val ms = SystemClock.elapsedRealtime() - t0
        if (timedOut.get() && outcome != "OK") outcome = "TIMEOUT"

        val after = monitor.activeConn()
        val changed = before.type != after.type || before.handle != after.handle || monitor.changes != changesBefore
        val vpn = before.vpn || after.vpn
        val valid = !changed && !vpn && after.type == cfg.intended
        if (vpn) note = (note + " VPN_ACTIVE").trim()
        val speed: Double? =
            if (type == "DOWNLOAD" && outcome == "OK" && ms > 0) bytes * 8.0 / ((ms / 1000.0) * 1000000.0) else null

        rec.add(
            type, cfg, seq, before.type, after.type, changed, valid, sig,
            ms, bytes, speed, if (http >= 0) http else null, outcome, note
        )
        return Out(ms, bytes, outcome, valid, speed)
    }
}
