package cc.spoteez.presence

import android.app.AlarmManager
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
import android.os.PowerManager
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
    private class Watched(val id: String, val controller: MediaController) {
        lateinit var callback: MediaController.Callback
        /** Reading it from the player every time would copy the cover as well. */
        var info = Info(controller.metadata)
    }

    private class Info(meta: MediaMetadata?) {
        val mediaId = meta?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        val title = text(meta, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
        val artist = text(
            meta, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
            MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
        )
        val album = text(meta, MediaMetadata.METADATA_KEY_ALBUM)
        val cover = listOf(
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
        ).firstNotNullOfOrNull { k -> Apps.publicCover(meta?.getString(k)) }
        val durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val ad = meta?.getLong("android.media.metadata.ADVERTISEMENT") == 1L || mediaId?.startsWith("spotify:ad:") == true

        private fun text(meta: MediaMetadata?, vararg keys: String) =
            keys.firstNotNullOfOrNull { k -> meta?.getText(k)?.toString()?.takeIf(String::isNotBlank) }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val tracker get() = app.tracker
    private val evaluate = Runnable { evaluate() }
    private val alarms by lazy { getSystemService(AlarmManager::class.java) }
    private val onAlarm = AlarmManager.OnAlarmListener { evaluate() }
    private var watched = LinkedHashMap<MediaSession.Token, Watched>()
    private val domains = HashMap<MediaSession.Token, String>()
    private var nextId = 0
    private var soon = false
    private var rulesJob: Job? = null

    private val component by lazy { ComponentName(this, MediaListener::class.java) }
    private val manager by lazy { getSystemService(MediaSessionManager::class.java) }
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spoteez:status")
            .apply { setReferenceCounted(false) }
    }
    private val onSessions = MediaSessionManager.OnActiveSessionsChangedListener { watch(it.orEmpty()) }

    override fun onListenerConnected() {
        manager.removeOnActiveSessionsChangedListener(onSessions)
        val sessions = try {
            manager.addOnActiveSessionsChangedListener(onSessions, component, handler)
            manager.getActiveSessions(component)
        } catch (e: SecurityException) {
            // Access was taken away while we were being connected.
            return
        }
        app.live.value = Live(connected = true)
        watch(sessions)
        rulesJob?.cancel()
        rulesJob = app.scope.launch {
            app.rulesFlow.collect {
                // A browser may have just been allowed, and old site names may be out of date.
                domains.clear()
                runCatching { activeNotifications }.getOrNull()?.forEach { runCatching { readDomain(it) } }
                soon()
            }
        }
        handler.postDelayed({ if (app.live.value.now == null) app.sender.clearLeftover() }, LEFTOVER_MS)
        KeepAlive.sync(this)
    }

    override fun onListenerDisconnected() {
        release()
        KeepAlive.sync(this)
        if (hasAccess(this)) requestRebind(component)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        rulesJob?.cancel()
        manager.removeOnActiveSessionsChangedListener(onSessions)
        watch(emptyList())
        cancelLook()
        soon = false
        // Two passes: the first notices the silence, the second one is past the grace period.
        run(emptyList(), SystemClock.elapsedRealtime())
        run(emptyList(), SystemClock.elapsedRealtime() + Tracker.IDLE_MS)
        app.live.value = Live()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (runCatching { readDomain(sbn) }.getOrDefault(false)) soon()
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
            fresh[c.sessionToken] = watched.remove(c.sessionToken) ?: Watched("s${nextId++}", c).also {
                it.callback = callback(it)
                c.registerCallback(it.callback, handler)
            }
        }
        watched.values.forEach { it.controller.unregisterCallback(it.callback) }
        watched = fresh
        domains.keys.retainAll { it in fresh || controllers.isEmpty() }
        soon()
    }

    private fun callback(w: Watched) = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = soon()
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            w.info = Info(metadata)
            soon()
        }

        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = soon()
        override fun onSessionDestroyed() = soon()
    }

    /** Players fire several callbacks per change, so they are handled together. */
    private fun soon() {
        // A player that never stops firing must not put this off forever.
        if (soon) return
        soon = true
        // With the screen off the processor may fall asleep right after the player's call.
        wakeLock.acquire(SEND_MS)
        cancelLook()
        handler.postDelayed(evaluate, 100)
    }

    private fun evaluate() {
        soon = false
        cancelLook()
        val now = SystemClock.elapsedRealtime()
        val sessions = watched.values.mapNotNull { w -> runCatching { snapshot(w, now) }.getOrNull() }
        val wake = run(sessions, now)
        val playing = tracker.nowPlaying
        app.live.value = Live(true, playing, if (playing == null) Tracker.silent(sessions, app.rules) else null)
        // The look itself may have changed the settings, and then the next one is already on its way.
        if (wake == null || soon) return
        if (wake <= SHORT_WAKE_MS) {
            wakeLock.acquire(wake + SEND_MS)
            handler.postDelayed(evaluate, wake)
        } else {
            // Handler timers stand still while the phone sleeps, an alarm wakes it up.
            alarms.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, now + wake, "spoteez:look", onAlarm, handler)
        }
    }

    private fun cancelLook() {
        handler.removeCallbacks(evaluate)
        alarms.cancel(onAlarm)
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
                is Action.Listen -> {
                    app.store.counted.update { tracker.counted }
                    app.sender.post(action)
                }
                is Action.Clear -> app.sender.post(action)
            }
        }
        return result.wakeInMs
    }

    private fun snapshot(w: Watched, now: Long): Session {
        val c = w.controller
        val info = w.info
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
        return Session(
            id = w.id,
            pkg = c.packageName,
            title = info.title,
            artist = info.artist,
            album = info.album,
            cover = info.cover,
            durationMs = info.durationMs,
            positionMs = position,
            speed = state?.playbackSpeed ?: 1f,
            play = play,
            ad = info.ad,
            remote = c.playbackInfo.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_REMOTE,
            mediaId = info.mediaId,
            domain = domains[c.sessionToken],
            changedAt = state?.lastPositionUpdateTime?.takeIf { it > 0 },
        )
    }

    companion object {
        private const val LEFTOVER_MS = 10_000L
        private const val SHORT_WAKE_MS = 5_000L
        private const val SEND_MS = 10_000L

        fun component(context: Context) = ComponentName(context, MediaListener::class.java)

        fun hasAccess(context: Context): Boolean =
            android.provider.Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
                .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == component(context) }
    }
}
