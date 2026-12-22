package dev.at.robot

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.util.Log

/* What the Echo is playing (the music, other apps' sound), as AT's echo canceller's reference: Android's playback
 * capture (Android 10+). It needs a media projection, which Android gives at once (no dialog) because AT is allowed
 * once from a PC:  adb shell appops set dev.at.robot PROJECT_MEDIA allow
 * ProjectionActivity asks for it (invisible, a moment) whenever her ears start; Capture records it at 16 kHz mono. */
object Capture {
    private const val TAG = "AT"
    const val RATE = 16000
    @Volatile var projection: MediaProjection? = null; private set
    @Volatile private var waiting: ((MediaProjection?) -> Unit)? = null

    /* a projection (asked for if there is none); the answer comes on the main thread */
    fun obtain(c: Context, then: (MediaProjection?) -> Unit) {
        projection?.let { then(it); return }
        waiting = then
        c.startActivity(Intent(c, ProjectionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    internal fun got(c: Context, code: Int, data: Intent?) {
        val p = if (code == Activity.RESULT_OK && data != null) try {
            (c.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(code, data)
        } catch (e: Exception) { Log.w(TAG, "capture: ${e.message}"); null } else null
        if (p == null) Log.w(TAG, "capture: no projection (adb shell appops set dev.at.robot PROJECT_MEDIA allow)")
        else { Log.i(TAG, "capture: projection ready"); p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { projection = null } }, null) }
        projection = p
        val w = waiting; waiting = null; w?.invoke(p)
    }

    /* a recorder of what the Echo plays (music, games, other apps; not AT's own voice: it is USAGE_ASSISTANT) */
    fun recorder(p: MediaProjection): AudioRecord? = try {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(p)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build()
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        AudioRecord.Builder().setAudioPlaybackCaptureConfig(cfg)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(min, 6400)).build()
    } catch (e: Exception) { Log.w(TAG, "capture: recorder ${e.message}"); null }
}

/* invisible: asks Android for the media projection and passes it on */
class ProjectionActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val m = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try { startActivityForResult(m.createScreenCaptureIntent(), 1) } catch (e: Exception) { Capture.got(this, RESULT_CANCELED, null); finish() }
    }
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, code: Int, data: Intent?) {
        super.onActivityResult(req, code, data)
        Capture.got(applicationContext, code, data)
        finish(); overridePendingTransition(0, 0)
    }
}
