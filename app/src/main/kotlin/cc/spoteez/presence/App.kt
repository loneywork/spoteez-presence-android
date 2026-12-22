package cc.spoteez.presence

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** What the listener sees right now, for the screen and the ongoing notification. */
data class Live(val connected: Boolean = false, val now: Track? = null, val silent: Silent? = null)

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: Store
    lateinit var sender: Sender
    lateinit var tracker: Tracker
    lateinit var pairing: Pairing
    val live = MutableStateFlow(Live())
    val browsers = MutableStateFlow(Apps.browsers)

    val rules get() = store.settings.value.rules(browsers.value)
    val rulesFlow by lazy { combine(store.settings.flow, browsers) { s, b -> s.rules(b) }.distinctUntilChanged() }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        tracker = Tracker(store.counted.value)
        sender = Sender(
            { store.settings.value.token }, { rules }, store.queue, store.delivered,
            UrlHttp(BuildConfig.API_URL), scope, Dispatchers.IO,
            clock = SystemClock::elapsedRealtime, wallSec = { System.currentTimeMillis() / 1000 },
        )
        pairing = Pairing(UrlHttp(BuildConfig.PAIR_URL), scope, Dispatchers.IO, SystemClock::elapsedRealtime) { token ->
            val me = sender.check(token).second
            if (me != null) connect(token, me)
            me != null
        }
        findBrowsers()
        sender.start()
        scope.launch { rulesFlow.collect { sender.retry() } }
        Notices.createChannels(this)
        try {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        scope.launch { sender.retry() }
                    }
                },
            )
        } catch (e: SecurityException) {
            // A known Android 11 bug; the sender's own retries cover for it.
            Log.w("SpoTEEZ", "no network callback", e)
        }
    }

    /** Any app that opens web links; new ones may have been installed since the last look. */
    fun findBrowsers() {
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE)
        val found = packageManager.queryIntentActivities(web, PackageManager.MATCH_ALL).map { it.activityInfo.packageName }
        browsers.value = Apps.browsers + found
    }

    fun setMode(pkg: String, mode: AppMode) = store.settings.update {
        it.copy(modes = it.modes + (pkg to mode), asked = it.asked + pkg, seen = it.seen + pkg)
    }

    /** Back to how it was before the person chose anything. */
    fun forget(pkg: String) = store.settings.update {
        it.copy(modes = it.modes - pkg, asked = it.asked - pkg, seen = it.seen - pkg)
    }

    /** Unsent history belongs to a person, so it survives a new token but not a new account. */
    fun connect(token: String, me: Me) {
        val before = store.settings.value
        val same = before.userId == null || before.userId == me.userId
        if (!same) store.queue.update { emptyList() }
        store.settings.update { it.copy(token = token, userId = me.userId) }
        sender.reconnect(before.token, same)
    }

    fun disconnect() {
        store.settings.value.token?.let { token ->
            sender.disconnect(token)
            // A token of our own is of no use to anyone else, so the bot should forget this phone too.
            if (token.startsWith(DEVICE_TOKEN)) scope.launch(Dispatchers.IO) { UrlHttp(BuildConfig.PAIR_URL).send("DELETE", "/device", token, null) }
        }
        store.settings.update { it.copy(token = null, userId = null) }
        store.queue.update { emptyList() }
        KeepAlive.sync(this)
    }

    fun setPaused(paused: Boolean) = store.settings.update { it.copy(paused = paused) }
}

/** Tokens given out by pairing; the ones people paste start with stu_. */
const val DEVICE_TOKEN = "spd_"

val android.content.Context.app: App get() = applicationContext as App
