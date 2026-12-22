package cc.spoteez.presence

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri

object Notices {
    const val KEEP_ALIVE_ID = 1
    private const val ASK_ID = 2
    private const val UPDATE_ID = 3
    private const val UPDATES = "updates"
    private const val STATUS = "status"
    private const val NEW_APPS = "new_apps"

    fun createChannels(context: Context) {
        val m = context.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(
            NotificationChannel(STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) },
        )
        m.createNotificationChannel(
            NotificationChannel(NEW_APPS, context.getString(R.string.channel_new_apps), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { setSound(null, null) },
        )
        m.createNotificationChannel(
            NotificationChannel(UPDATES, context.getString(R.string.channel_updates), NotificationManager.IMPORTANCE_LOW),
        )
    }

    /** Returns false if it cannot be seen, so that the version is told about later. */
    fun update(context: Context, update: Update): Boolean {
        val m = context.getSystemService(NotificationManager::class.java)
        if (!m.areNotificationsEnabled()) return false
        val download = PendingIntent.getActivity(
            context, 0, Intent(Intent.ACTION_VIEW, Uri.parse(update.url)), PendingIntent.FLAG_IMMUTABLE,
        )
        m.notify(
            UPDATE_ID,
            Notification.Builder(context, UPDATES)
                .setSmallIcon(R.drawable.ic_teez)
                .setContentTitle(context.getString(R.string.update_title, update.version))
                .setContentText(context.getString(R.string.update_tap))
                .setContentIntent(download)
                .setAutoCancel(true)
                .build(),
        )
        return true
    }

    fun allowed(context: Context): Boolean {
        val m = context.getSystemService(NotificationManager::class.java)
        return m.areNotificationsEnabled() &&
            m.getNotificationChannel(NEW_APPS)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** Returns false if the person cannot see the question, so that it can be asked again later. */
    fun ask(context: Context, pkg: String): Boolean {
        if (!allowed(context)) return false
        val label = context.appLabel(pkg)
        val choices = Apps.choices(pkg, context.app.browsers.value)
        val browser = AppMode.BROWSER in choices
        val text = context.getString(if (browser) R.string.ask_browser_text else R.string.ask_text)
        val n = Notification.Builder(context, NEW_APPS)
            .setSmallIcon(R.drawable.ic_teez)
            .setContentTitle(context.getString(R.string.ask_title, label))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
        for (mode in choices) {
            n.addAction(Notification.Action.Builder(null as Icon?, context.getString(answerName(mode)), answer(context, pkg, mode)).build())
        }
        context.getSystemService(NotificationManager::class.java).notify(pkg, ASK_ID, n.build())
        return true
    }

    fun cancelAsk(context: Context, pkg: String) =
        context.getSystemService(NotificationManager::class.java).cancel(pkg, ASK_ID)

    fun keepAlive(context: Context, live: Live, paused: Boolean, problems: Set<Problem>, game: Game?): Notification {
        val now = live.now
        val (title, text) = when {
            Problem.BAD_TOKEN in problems -> R.string.stopped to context.getString(R.string.stopped_token)
            paused -> R.string.paused to null
            now == null && game != null -> R.string.sending to game.name
            now == null -> R.string.nothing to null
            Problem.OFFLINE in problems || Problem.SERVER in problems -> R.string.waiting_net to describe(now)
            else -> R.string.sending to describe(now)
        }
        val toggle = PendingIntent.getBroadcast(
            context, 0, Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.PAUSE).putExtra("paused", !paused),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(context, STATUS)
            .setSmallIcon(R.drawable.ic_teez)
            .setContentTitle(context.getString(title))
            .setContentText(text)
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .apply {
                if (Problem.BAD_TOKEN !in problems) {
                    val label = context.getString(if (paused) R.string.resume else R.string.pause)
                    addAction(Notification.Action.Builder(null as Icon?, label, toggle).build())
                }
            }
            .build()
    }

    private fun describe(t: Track) = if (t.artist == t.videoSource) t.title else "${t.title} — ${t.artist}"

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun answer(context: Context, pkg: String, mode: AppMode) = PendingIntent.getBroadcast(
        context, 0,
        Intent(context, ActionReceiver::class.java).setAction(ActionReceiver.ANSWER)
            .setData(Uri.fromParts("app", pkg, mode.name)),
        PendingIntent.FLAG_IMMUTABLE,
    )
}

/** Buttons in our own notifications. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PAUSE -> context.app.setPaused(intent.getBooleanExtra("paused", false))
            ANSWER -> {
                val data = intent.data ?: return
                context.app.setMode(data.schemeSpecificPart, AppMode.valueOf(data.fragment ?: return))
                Notices.cancelAsk(context, data.schemeSpecificPart)
            }
        }
    }

    companion object {
        const val PAUSE = "cc.spoteez.presence.PAUSE"
        const val ANSWER = "cc.spoteez.presence.ANSWER"
    }
}

fun Context.appLabel(pkg: String): String = runCatching {
    packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)
