package dev.at.robot

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState

/* What music is playing (any app with a media session: YouTube Music, Spotify...), for her now-playing card and the
 * island: the title, the artist, playing or paused, and its controls. Read every 2 s (her ears' senses call it). */
object NowPlaying {
    @Volatile var title: String? = null; private set
    @Volatile var artist: String = ""; private set
    @Volatile var playing = false; private set
    @Volatile var seenAt = 0L; private set
    @Volatile private var controller: MediaController? = null

    fun refresh(c: Context) {
        try {
            val msm = c.getSystemService(MediaSessionManager::class.java)
            val all = msm.getActiveSessions(ComponentName(c, MediaListener::class.java))
            val m = all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                ?: all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PAUSED && it.metadata != null }
            if (m == null) { if (System.currentTimeMillis() - seenAt > 60_000) { title = null; controller = null }; playing = false; return }
            val md = m.metadata
            title = md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: ""
            playing = m.playbackState?.state == PlaybackState.STATE_PLAYING
            controller = m; seenAt = System.currentTimeMillis()
        } catch (e: Exception) { }
    }

    /* the buttons: prev, toggle, next */
    fun prev() { controller?.transportControls?.skipToPrevious() }
    fun next() { controller?.transportControls?.skipToNext() }
    fun toggle() { controller?.let { if (playing) it.transportControls.pause() else it.transportControls.play(); playing = !playing } }
}
