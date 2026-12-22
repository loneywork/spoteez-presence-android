package cc.spoteez.presence

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.util.Log
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * A foreground service with nothing to do but keep the system from freezing or killing the listener:
 * Android 17 QPR2 freezes idle ones, and most vendors put unused apps to sleep.
 */
class KeepAlive : Service() {
    private var job: Job? = null
    private var watch: Job? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = Notices.keepAlive(this, app.live.value, app.store.settings.value.paused, app.sender.problem.value, app.games.game.value)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(Notices.KEEP_ALIVE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(Notices.KEEP_ALIVE_ID, n)
        }
        if (!wanted(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        running = this
        if (watch == null) {
            // Some phones restart this service after killing the app but forget about the listener.
            watch = app.scope.launch {
                app.live.map { it.connected }.distinctUntilChanged().collectLatest { connected ->
                    var pause = 10_000L
                    while (!connected) {
                        delay(pause)
                        // The access may have been taken away, and then there is nothing to keep alive.
                        sync(this@KeepAlive)
                        Rebind.ifNeeded(this@KeepAlive)
                        pause = (pause * 2).coerceAtMost(15 * 60_000L)
                    }
                }
            }
        }
        if (job == null) {
            job = app.scope.launch {
                combine(app.live, app.store.settings.flow, app.sender.problem, app.games.game) { live, s, problems, game ->
                    Notices.keepAlive(this@KeepAlive, live, s.paused, problems, game)
                }.collect {
                    getSystemService(android.app.NotificationManager::class.java)
                        .notify(Notices.KEEP_ALIVE_ID, it)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        watch?.cancel()
        if (running === this) running = null
        super.onDestroy()
    }

    companion object {
        private var running: KeepAlive? = null

        fun wanted(context: Context): Boolean {
            val s = context.app.store.settings.value
            // The system connects the listener a moment before it writes the access down.
            val access = context.app.live.value.connected || MediaListener.hasAccess(context)
            // Games are looked for on a timer, which needs the process to stay.
            return s.token != null && access && (s.keepAlive || s.games)
        }

        fun sync(context: Context) {
            if (!wanted(context)) {
                // A service still being started stops itself: stopping it from outside would crash the app.
                running?.stopSelf()
                running = null
                return
            }
            if (running != null) return
            try {
                context.startForegroundService(Intent(context, KeepAlive::class.java))
            } catch (e: IllegalStateException) {
                // Android 12+ may refuse a start from the background; the next start comes with the screen or a reboot.
                Log.w("SpoTEEZ", "keep-alive service was not allowed to start", e)
            }
        }
    }
}

/** After a reboot or an update some phones forget to bind the listener again. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!MediaListener.hasAccess(context)) return
        KeepAlive.sync(context)
        val pending = goAsync()
        Rebind.ifNeeded(context) { pending.finish() }
    }
}

object Rebind {
    fun ifNeeded(context: Context, done: () -> Unit = {}) {
        val app = context.app
        if (app.live.value.connected || !MediaListener.hasAccess(app)) return done()
        val component = MediaListener.component(app)
        NotificationListenerService.requestRebind(component)
        Handler(Looper.getMainLooper()).postDelayed({
            if (!app.live.value.connected && Build.VERSION.SDK_INT >= 34) {
                NotificationListenerService.requestUnbind(component)
                NotificationListenerService.requestRebind(component)
            } else if (!app.live.value.connected) {
                // Keep these two together: Android 15+ drops the access of a component it finds disabled.
                val pm = app.packageManager
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
            done()
        }, 7_000)
    }
}
