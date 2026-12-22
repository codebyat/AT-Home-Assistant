package dev.at.robot

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import java.io.File
import kotlin.math.ln

/* Keeping AT going for days on her own:
 *   a crash is written to files/crash.txt (Settings → Device shows the last one), and she starts again 3 s later;
 *   restart(): the same, on purpose (the ears' watchdog: no sound from the microphone for 15 s). */
object Keeper {
    private const val TAG = "AT"

    @Volatile private var installed = false
    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val f = File(app.getExternalFilesDir(null), "crash.txt")
                val text = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) +
                    " on ${t.name}\n" + Log.getStackTraceString(e).take(6000) + "\n\n"
                f.writeText((text + (if (f.exists()) f.readText() else "")).take(30_000))
                Log.e(TAG, "crash", e)
                later(app)
            } catch (x: Exception) {}
            old?.uncaughtException(t, e)
        }
    }

    fun lastCrash(c: Context): String? = try {
        File(c.getExternalFilesDir(null), "crash.txt").takeIf { it.exists() }?.readText()?.substringBefore("\n\n")?.take(600)
    } catch (e: Exception) { null }

    fun restart(c: Context, why: String) {
        Log.w(TAG, "keeper: restarting ($why)")
        later(c.applicationContext)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun later(c: Context) {
        val pi = PendingIntent.getActivity(c, 7, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        (c.getSystemService(Context.ALARM_SERVICE) as AlarmManager).setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 3000, pi)
    }
}

/* The screen's brightness from the Echo's light sensor (Settings → Screen → Auto brightness): dim in a dark room,
 * bright in daylight, eased so it never jumps. Needs AT to be allowed to change system settings. */
class AutoBright(private val c: Context) : SensorEventListener {
    private val sm = c.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var lux = -1f
    private var shown = -1
    private var on = false

    fun start() {
        val s = sm.getDefaultSensor(Sensor.TYPE_LIGHT) ?: run { Log.i("AT", "bright: no light sensor"); return }
        on = sm.registerListener(this, s, SensorManager.SENSOR_DELAY_NORMAL)
    }
    fun stop() { if (on) sm.unregisterListener(this); on = false }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
    override fun onSensorChanged(e: SensorEvent) {
        if (!Settings.autoBrightness(c) || !android.provider.Settings.System.canWrite(c)) return
        val l = e.values[0].coerceAtLeast(0f)
        lux = if (lux < 0) l else lux * 0.85f + l * 0.15f
        // about 12 in the dark, 255 from 1000 lux, on a log scale
        val want = (12 + (243 * (ln(1 + lux) / ln(1001f)))).toInt().coerceIn(8, 255)
        if (shown >= 0 && kotlin.math.abs(want - shown) < 6) return
        shown = want
        try {
            val cr = c.contentResolver
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
            android.provider.Settings.System.putInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, want)
        } catch (x: Exception) { Log.w("AT", "bright: ${x.message}") }
    }
}
