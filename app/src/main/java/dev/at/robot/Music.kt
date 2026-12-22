package dev.at.robot

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.util.Log

/* "Play X" that really plays, as Google Assistant and car screens do it: the music app's own media controls are
 * asked to play from a search (playFromSearch), not its search page opened.
 *   0. YouTube Music: the song's own link (videoId), which plays at once;
 *   1. its media browser service, without opening the app (the app may refuse an unknown caller);
 *   2. else the app is opened and its media session, once it has one, is asked (MediaSessionManager: needs AT to be
 *      a notification listener, MediaListener, allowed once with adb: cmd notification allow_listener ...);
 *   3. else its search page, as before.
 * Once it plays, AT's face comes back to the front (the music goes on behind her). */
object Music {
    private const val TAG = "AT"
    private val main = Handler(Looper.getMainLooper())
    private const val YTM = "com.google.android.apps.youtube.music"
    private val http by lazy { okhttp3.OkHttpClient.Builder().callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build() }

    fun play(c: Context, pkg: String, query: String) {
        if (pkg != YTM) { main.post { viaBrowser(c, pkg, query) }; return }
        Thread({
            val id = videoId(query)
            main.post { if (id != null) viaLink(c, pkg, query, id) else viaBrowser(c, pkg, query) }
        }, "at-music").start()
    }

    /* YouTube Music refuses playFromSearch from anyone but Google ("Cannot play track"), but a song's own link
     * (music.youtube.com/watch?v=...) plays at once: its id is the first video on YouTube's search page (no key) */
    private fun videoId(query: String): String? = try {
        val url = "https://www.youtube.com/results?search_query=" + java.net.URLEncoder.encode(query, "UTF-8")
        val req = okhttp3.Request.Builder().url(url).header("Accept-Language", "en")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36").build()
        val html = http.newCall(req).execute().use { it.body?.string() ?: "" }
        // (the desktop page; the mobile one escapes its quotes as \x22)
        (Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"").find(html) ?: Regex("videoId\\\\x22:\\\\x22([A-Za-z0-9_-]{11})").find(html))?.groupValues?.get(1)
            .also { Log.i(TAG, "music: \"$query\" is video $it (page ${html.length} chars)") }
    } catch (e: Exception) { Log.w(TAG, "music: search ${e.message}"); null }

    private fun viaLink(c: Context, pkg: String, query: String, id: String) {
        val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://music.youtube.com/watch?v=$id"))
            .setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (e: Exception) { Log.w(TAG, "music: link ${e.message}"); viaBrowser(c, pkg, query); return }
        // playing within 10 s? then her face again (the music goes on behind her)
        val msm = c.getSystemService(MediaSessionManager::class.java)
        val me = ComponentName(c, MediaListener::class.java)
        var tries = 0
        val check = object : Runnable {
            override fun run() {
                val playing = try { msm.getActiveSessions(me).any { it.packageName == pkg && it.playbackState?.state == PlaybackState.STATE_PLAYING } } catch (e: SecurityException) { false }
                if (playing) { Log.i(TAG, "music: playing"); home(c, 1500); return }
                if (++tries < 20) main.postDelayed(this, 500) else Log.i(TAG, "music: the link opened, not playing yet")
            }
        }
        main.postDelayed(check, 1000)
    }

    private fun viaBrowser(c: Context, pkg: String, query: String) {
        val svc = c.packageManager.queryIntentServices(Intent("android.media.browse.MediaBrowserService").setPackage(pkg), 0).firstOrNull()
        if (svc == null) { viaSession(c, pkg, query); return }
        var browser: MediaBrowser? = null
        var done = false
        val giveUp = Runnable { if (!done) { done = true; Log.i(TAG, "music: no answer from the browser"); browser?.disconnect(); viaSession(c, pkg, query) } }
        browser = MediaBrowser(c, ComponentName(pkg, svc.serviceInfo.name), object : MediaBrowser.ConnectionCallback() {
            override fun onConnected() {
                if (done) return
                done = true; main.removeCallbacks(giveUp)
                val mc = MediaController(c, browser!!.sessionToken)
                Log.i(TAG, "music: browser connected, play from search \"$query\"")
                mc.transportControls.playFromSearch(query, Bundle())
                confirm(c, mc, pkg, query, browser)
            }
            override fun onConnectionFailed() {
                if (done) return
                done = true; main.removeCallbacks(giveUp)
                Log.i(TAG, "music: the browser refused AT")
                viaSession(c, pkg, query)
            }
        }, null)
        main.postDelayed(giveUp, 4000)
        try { browser.connect() } catch (e: Exception) { main.removeCallbacks(giveUp); done = true; viaSession(c, pkg, query) }
    }

    /* is it playing within 6 s? then AT's face comes back; if not, the next way */
    private fun confirm(c: Context, mc: MediaController, pkg: String, query: String, browser: MediaBrowser?) {
        var tries = 0; var last: Int? = -1
        val check = object : Runnable {
            override fun run() {
                val st = mc.playbackState?.state
                if (st != last) { last = st; Log.d(TAG, "music: state $st ${mc.playbackState?.errorMessage ?: ""}") }
                if (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING) {
                    Log.i(TAG, "music: playing")
                    main.postDelayed({ browser?.disconnect() }, 2000)
                    home(c, 1500)
                    return
                }
                if (++tries < 12) { main.postDelayed(this, 500); return }
                Log.i(TAG, "music: not playing after 6 s (state $st)")
                browser?.disconnect()
                if (browser != null) viaSession(c, pkg, query) else searchPage(c, pkg, query)
            }
        }
        main.postDelayed(check, 500)
    }

    private fun viaSession(c: Context, pkg: String, query: String) {
        val msm = c.getSystemService(MediaSessionManager::class.java)
        val me = ComponentName(c, MediaListener::class.java)
        // the app may have more than one session (YouTube Music: its player, and an idle one in an error state):
        // the one that can play from a search, not in error
        fun session(): MediaController? = try {
            msm.getActiveSessions(me).filter { it.packageName == pkg }
                .sortedByDescending { m -> val st = m.playbackState
                    (if ((st?.actions ?: 0L) and PlaybackState.ACTION_PLAY_FROM_SEARCH != 0L) 2 else 0) + (if (st?.state != PlaybackState.STATE_ERROR) 1 else 0) }
                .firstOrNull()
        } catch (e: SecurityException) { null }
        try { msm.getActiveSessions(me) } catch (e: SecurityException) {
            Log.w(TAG, "music: AT is not a notification listener (adb shell cmd notification allow_listener ${me.flattenToString()})")
            searchPage(c, pkg, query); return
        }
        var mc = session()
        // the app on screen first: YouTube Music without Premium refuses to play from the background ("Cannot play track")
        c.packageManager.getLaunchIntentForPackage(pkg)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        var tries = 0
        val wait = object : Runnable {
            override fun run() {
                mc = mc ?: session()
                val m = mc
                if (m != null) {
                    Log.i(TAG, "music: session ${m.tag}, play from search \"$query\"")
                    m.transportControls.playFromSearch(query, Bundle())
                    confirm(c, m, pkg, query, null)
                    return
                }
                if (++tries < 16) main.postDelayed(this, 500) else { Log.i(TAG, "music: no session"); searchPage(c, pkg, query) }
            }
        }
        main.postDelayed(wait, 2500)
    }

    private fun searchPage(c: Context, pkg: String, query: String) {
        Log.i(TAG, "music: the search page")
        val i = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(android.app.SearchManager.QUERY, query).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(i) } catch (e: Exception) { Log.w(TAG, "music: search page", e) }
    }

    private fun home(c: Context, delay: Long) = main.postDelayed({
        c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }, delay)
}

/* Only so Android lets AT see and control the music apps' media sessions; it does nothing with notifications */
class MediaListener : NotificationListenerService()
