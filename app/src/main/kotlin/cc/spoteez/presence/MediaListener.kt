package cc.spoteez.presence

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Notification access is what lets an app see other apps' media sessions.
 * Notifications themselves are ignored, except the site name in a browser's player notification.
 */
class MediaListener : NotificationListenerService() {
    private class Watched(val id: String, val controller: MediaController, val callback: MediaController.Callback)

    private val handler = Handler(Looper.getMainLooper())
    private val tracker = Tracker()
    private val evaluate = Runnable { evaluate() }
    private var watched = LinkedHashMap<MediaSession.Token, Watched>()
    private val domains = HashMap<MediaSession.Token, String>()
    private var nextId = 0
    private var rulesJob: Job? = null

    private val component by lazy { ComponentName(this, MediaListener::class.java) }
    private val manager by lazy { getSystemService(MediaSessionManager::class.java) }
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }

    override fun onListenerConnected() {
        manager.removeOnActiveSessionsChangedListener(onSessions)
        manager.addOnActiveSessionsChangedListener(onSessions, component, handler)
        app.live.value = Live(connected = true)
        watch(manager.getActiveSessions(component))
        rulesJob?.cancel()
        rulesJob = app.scope.launch {
            app.rulesFlow.collect {
                // A browser may have just been allowed, and old site names may be out of date.
                domains.clear()
                runCatching { activeNotifications }.getOrNull()?.forEach(::readDomain)
                soon()
            }
        }
        handler.postDelayed({ if (app.live.value.now == null) app.sender.clearLeftover() }, LEFTOVER_MS)
        KeepAlive.sync(this)
    }

    override fun onListenerDisconnected() {
        release()
        requestRebind(component)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        rulesJob?.cancel()
        manager.removeOnActiveSessionsChangedListener(onSessions)
        watch(emptyList())
        handler.removeCallbacks(evaluate)
        // Two passes: the first notices the silence, the second one is past the grace period.
        run(emptyList(), SystemClock.elapsedRealtime())
        run(emptyList(), SystemClock.elapsedRealtime() + Tracker.IDLE_MS)
        app.live.value = Live()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (readDomain(sbn)) soon()
    }

    private fun readDomain(sbn: StatusBarNotification): Boolean {
        if (app.rules.mode(sbn.packageName) != AppMode.BROWSER) return false
        val extras = sbn.notification.extras
        val token = if (Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            @Suppress("DEPRECATION") extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        } ?: return false
        val domain = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        if (domain == null) domains.remove(token) else domains[token] = domain
        return true
    }

    private fun watch(controllers: List<MediaController>) {
        val fresh = LinkedHashMap<MediaSession.Token, Watched>()
        for (c in controllers) {
            fresh[c.sessionToken] = watched.remove(c.sessionToken) ?: Watched("s${nextId++}", c, callback()).also {
                c.registerCallback(it.callback, handler)
            }
        }
        watched.values.forEach { it.controller.unregisterCallback(it.callback) }
        watched = fresh
        domains.keys.retainAll { it in fresh || controllers.isEmpty() }
        soon()
    }

    private fun callback() = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = soon()
        override fun onMetadataChanged(metadata: MediaMetadata?) = soon()
        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = soon()
        override fun onSessionDestroyed() = soon()
    }

    /** Players fire several callbacks per change, so they are handled together. */
    private fun soon() {
        handler.removeCallbacks(evaluate)
        handler.postDelayed(evaluate, 100)
    }

    private fun evaluate() {
        val now = SystemClock.elapsedRealtime()
        val wake = run(watched.values.mapNotNull { w -> runCatching { snapshot(w, now) }.getOrNull() }, now)
        app.live.value = Live(connected = true, now = tracker.nowPlaying)
        handler.removeCallbacks(evaluate)
        if (wake != null) handler.postDelayed(evaluate, wake)
    }

    private fun run(sessions: List<Session>, now: Long): Long? {
        val settings = app.store.settings
        val result = tracker.update(sessions, app.rules, now, System.currentTimeMillis() / 1000)
        for (action in result.actions) {
            when (action) {
                is Action.Ask -> {
                    app.findBrowsers()
                    val shown = Notices.ask(this, action.pkg)
                    settings.update {
                        it.copy(asked = if (shown) it.asked + action.pkg else it.asked, seen = it.seen + action.pkg)
                    }
                }
                is Action.NowPlaying -> {
                    settings.update { it.copy(seen = it.seen + action.track.pkg) }
                    app.sender.post(action)
                }
                else -> app.sender.post(action)
            }
        }
        return result.wakeInMs
    }

    private fun snapshot(w: Watched, now: Long): Session {
        val c = w.controller
        val meta = c.metadata
        val state = c.playbackState
        val play = when (state?.state) {
            PlaybackState.STATE_PLAYING, PlaybackState.STATE_FAST_FORWARDING, PlaybackState.STATE_REWINDING -> Play.PLAYING
            PlaybackState.STATE_BUFFERING, PlaybackState.STATE_CONNECTING, PlaybackState.STATE_SKIPPING_TO_NEXT,
            PlaybackState.STATE_SKIPPING_TO_PREVIOUS, PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> Play.BUFFERING
            else -> Play.PAUSED
        }
        val position = state?.position?.takeIf { it >= 0 }?.let {
            if (play == Play.PLAYING && state.lastPositionUpdateTime > 0) {
                it + ((now - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
            } else {
                it
            }
        }
        fun text(vararg keys: String) = keys.firstNotNullOfOrNull { k -> meta?.getText(k)?.toString()?.takeIf(String::isNotBlank) }
        val mediaId = meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        return Session(
            id = w.id,
            pkg = c.packageName,
            title = text(MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE),
            artist = text(
                MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
            ),
            album = text(MediaMetadata.METADATA_KEY_ALBUM),
            cover = listOf(
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
            ).firstNotNullOfOrNull { k -> meta?.getString(k)?.takeIf { it.startsWith("http") } },
            durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION),
            positionMs = position,
            speed = state?.playbackSpeed ?: 1f,
            play = play,
            ad = meta?.getLong("android.media.metadata.ADVERTISEMENT") == 1L || mediaId?.startsWith("spotify:ad:") == true,
            remote = c.playbackInfo.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE,
            mediaId = mediaId,
            domain = domains[c.sessionToken],
        )
    }

    companion object {
        private const val LEFTOVER_MS = 10_000L

        fun component(context: Context) = ComponentName(context, MediaListener::class.java)

        fun hasAccess(context: Context): Boolean =
            android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component(context) }
    }
}
