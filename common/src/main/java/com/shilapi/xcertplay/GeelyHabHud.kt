package com.shilapi.xcertplay

import android.content.Context
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.shilapi.xcertplay.glance.CarPlayGlance
import com.shilapi.xcertplay.host.R
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** All driver operations, including release, run on the same worker. */
internal object GeelyHabHud {
    private const val ENABLED = "geelyHabHud"
    private const val PENDING = "pendingClear"
    private const val FRAME_INTERVAL_MS = 50L
    private val worker by lazy { Executors.newSingleThreadScheduledExecutor() }
    private var updates: ScheduledFuture<*>? = null
    private var sink: HudSink? = null
    private var previous: HudFrame? = null
    @Volatile private var status = "idle"
    @Volatile private var lastFailure: String? = null
    @Volatile private var frames = 0L

    private fun prefs(context: Context) = context.getSharedPreferences("geely_hab_hud", Context.MODE_PRIVATE)
    private fun owesClear(context: Context) = prefs(context).getString(PENDING, null) == Build.FINGERPRINT
    fun enabled(context: Context) = prefs(context).getBoolean(ENABLED, false)

    // Only enter an endpoint after validating its ABI and HUD service on this exact firmware.
    private fun endpoint(context: Context): Int? {
        val resources = context.resources
        if (Build.FINGERPRINT !in resources.getStringArray(R.array.geely_hab_fingerprints)) return null
        return resources.getInteger(R.integer.geely_hab_endpoint).takeIf { it > 0 }
    }

    fun report(context: Context) = "Geely HAB HUD: enabled=${enabled(context)}; " +
        "build=${Build.FINGERPRINT}; endpoint=${endpoint(context) ?: "unknown"}; " +
        "state=$status; submitted=$frames; lastFailure=${lastFailure ?: "none"}; pendingClear=${owesClear(context)}"

    fun setEnabled(context: Context, value: Boolean, onFailure: (Int) -> Unit) {
        val app = context.applicationContext
        if (!GeelyClusterDisplay.supported()) return
        prefs(app).edit().putBoolean(ENABLED, value).apply()
        worker.execute {
            stop(app)
            if (!value || !enabled(app)) return@execute
            if (endpoint(app) == null) {
                // Record app-domain access independently of the missing endpoint, without sending data.
                val reason = try {
                    val fd = Os.open("/dev/hab", OsConstants.O_RDWR or OsConstants.O_CLOEXEC, 0)
                    Os.close(fd)
                    status = "open OK; endpoint unknown"
                    R.string.settings_geely_hab_unknown
                } catch (e: ErrnoException) {
                    status = "device access: ${e.message} errno=${e.errno}; endpoint unknown"
                    R.string.settings_geely_hab_access
                }
                lastFailure = status
                prefs(app).edit().putBoolean(ENABLED, false).apply()
                onFailure(reason)
            } else if (CarPlayBackgroundSession.active) start(app) else status = "waiting for CarPlay"
        }
    }

    fun session(context: Context, active: Boolean) {
        if (!GeelyClusterDisplay.supported()) return
        val app = context.applicationContext
        if (!enabled(app) && !owesClear(app)) return
        worker.execute {
            stop(app)
            if (active && enabled(app)) start(app)
        }
    }

    fun recover(context: Context) {
        if (!GeelyClusterDisplay.supported()) return
        val app = context.applicationContext
        if (!owesClear(app)) return
        worker.execute {
            if (sink == null && owesClear(app)) {
                val endpoint = endpoint(app) ?: return@execute
                guarded(app) {
                    sink = HabHudSink(app, endpoint)
                    stop(app)
                }
            }
        }
    }

    private fun start(app: Context) {
        val endpoint = endpoint(app) ?: run {
            status = "endpoint unknown"
            return
        }
        frames = 0
        guarded(app) {
            val output = HabHudSink(app, endpoint)
            sink = output
            if (!prefs(app).edit().putString(PENDING, Build.FINGERPRINT).commit()) throw IOException("persist HUD ownership")
            output.clear()
            status = "ready"
            updates = worker.scheduleWithFixedDelay({ guarded(app) { render() } }, 0, FRAME_INTERVAL_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun render() {
        val output = sink ?: return
        val frame = HudFrame.from(CarPlayGlance.snapshot())
        if (frame == previous) return
        if (frame == null) output.clear() else output.show(frame)
        previous = frame
        frames++
        status = if (frame == null) "clear submitted" else "frame submitted"
    }

    private inline fun guarded(app: Context, operation: () -> Unit) {
        try {
            operation()
        } catch (e: Exception) {
            stop(app, e.toString())
        } catch (e: LinkageError) {
            stop(app, e.toString())
        }
    }

    private fun stop(app: Context, failure: String? = null) {
        updates?.cancel(false)
        updates = null
        previous = null
        val output = sink
        sink = null
        val problems = mutableListOf<String>()
        if (output != null) {
            try { output.clear() } catch (e: IOException) { problems.add(e.message.orEmpty()) }
            try { output.close() } catch (e: IOException) { problems.add(e.message.orEmpty()) }
            if (problems.isEmpty()) {
                prefs(app).edit().remove(PENDING).apply()
            }
        }
        if (failure != null) problems.add(0, failure)
        if (problems.isNotEmpty()) {
            lastFailure = problems.joinToString("; ")
            status = "failed"
        } else if (output != null) {
            status = "closed"
        }
    }
}
