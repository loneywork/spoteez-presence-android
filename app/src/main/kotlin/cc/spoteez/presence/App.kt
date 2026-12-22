package cc.spoteez.presence

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the listener sees right now, for the screen and the ongoing notification. */
data class Live(val connected: Boolean = false, val now: Track? = null)

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: Store
    lateinit var sender: Sender
    val live = MutableStateFlow(Live())

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        sender = Sender(
            store.settings, store.queue, UrlHttp(BuildConfig.API_URL), scope, Dispatchers.IO,
            clock = SystemClock::elapsedRealtime, wallSec = { System.currentTimeMillis() / 1000 },
        )
        sender.start()
        Notices.createChannels(this)
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    scope.launch { sender.retry() }
                }
            },
        )
    }

    fun setMode(pkg: String, mode: AppMode) = store.settings.update {
        it.copy(modes = it.modes + (pkg to mode), asked = it.asked + pkg, seen = it.seen + pkg)
    }

    fun disconnect() {
        store.settings.value.token?.let(sender::disconnect)
        store.settings.update { it.copy(token = null, userName = null) }
        store.queue.update { emptyList() }
        KeepAlive.sync(this)
    }

    fun setPaused(paused: Boolean) = store.settings.update { it.copy(paused = paused) }
}

val android.content.Context.app: App get() = applicationContext as App
