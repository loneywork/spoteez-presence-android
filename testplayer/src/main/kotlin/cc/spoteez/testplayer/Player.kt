package cc.spoteez.testplayer

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle

/** Controlled from adb: am start -n <id>/cc.spoteez.testplayer.PlayerActivity --es title T --es artist A --es state play */
class PlayerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onNewIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra("clip")?.let {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("test", it))
            return
        }
        startForegroundService(Intent(this, PlayerService::class.java).putExtras(intent.extras ?: Bundle()))
        moveTaskToBack(true)
    }
}

class PlayerService : Service() {
    private lateinit var session: MediaSession

    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "test").apply { isActive = true }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("media", "media", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val e = intent?.extras ?: Bundle()
        val title = e.getString("title", "Title")
        val artist = e.getString("artist")
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, e.getInt("dur", 200) * 1000L)
                .build(),
        )
        val state = if (e.getString("state", "play") == "play") PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(PlaybackState.Builder().setState(state, e.getInt("pos", 0) * 1000L, 1f).build())
        startForeground(
            1,
            Notification.Builder(this, "media").setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(title).setContentText(artist).setSubText(e.getString("sub"))
                .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken)).build(),
        )
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        session.release()
        super.onDestroy()
    }
}
