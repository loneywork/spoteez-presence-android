package cc.spoteez.presence

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the listener sees right now, for the screen and the ongoing notification. */
data class Live(val connected: Boolean = false, val now: Track? = null, val silent: Silent? = null)

class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    lateinit var store: Store
    lateinit var sender: Sender
    lateinit var tracker: Tracker
    lateinit var pairing: Pairing
    lateinit var games: GameWatcher
    private val sendLock by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "spoteez:send")
            .apply { setReferenceCounted(false) }
    }
    private val pairHttp = UrlHttp(BuildConfig.PAIR_URL)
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
            onLastfm = { state -> store.settings.update { it.copy(lastfm = state) } },
            stayAwake = { ms -> if (ms > 0) sendLock.acquire(ms) else if (sendLock.isHeld) sendLock.release() },
        )
        pairing = Pairing(
            pairHttp, scope, Dispatchers.IO, { System.currentTimeMillis() / 1000 }, store.pairing,
        ) { token, user -> connect(token, user?.id, user?.firstName ?: user?.username) }
        pairing.resume()
        games = GameWatcher(this, GameReporter(pairHttp, Dispatchers.IO, SystemClock::elapsedRealtime), scope, Dispatchers.IO)
        games.start()
        findBrowsers()
        sender.start()
        scope.launch {
            while (true) {
                checkUpdate(Updates.EVERY_MS)
                delay(Updates.ON_OPEN_MS)
            }
        }
        scope.launch { rulesFlow.collect { sender.retry() } }
        Notices.createChannels(this)
        try {
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        scope.launch {
                            sender.retry()
                            games.poke()
                            leave()
                        }
                    }
                },
            )
        } catch (e: SecurityException) {
            // A known Android 11 bug; the sender's own retries cover for it.
            Log.w("SpoTEEZ", "no network callback", e)
        }
    }

    /** Asks GitHub for the latest release, unless that was done less than [every] ms ago. */
    suspend fun checkUpdate(every: Long) {
        val s = store.settings.value
        val now = System.currentTimeMillis()
        if (BuildConfig.UPDATE_URL.isEmpty() || !s.checkUpdates || now - s.updateCheckedAt in 0 until every) return
        val reply = withContext(Dispatchers.IO) { UrlHttp(BuildConfig.UPDATE_URL).send("GET", "", null, null) }
        val release = runCatching { json.decodeFromString<Release>(reply.body) }.getOrNull()
        if (!reply.ok || release == null) return
        val update = Updates.found(release, BuildConfig.VERSION_NAME)
        store.settings.update { it.copy(update = update, updateCheckedAt = now) }
        if (update != null && update.version != store.settings.value.updateTold && Notices.update(this, update)) {
            store.settings.update { it.copy(updateTold = update.version) }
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
    fun connect(token: String, userId: Long?, name: String?) {
        val before = store.settings.value
        val same = before.userId == null || before.userId == userId
        if (!same) store.queue.update { emptyList() }
        store.settings.update {
            it.copy(
                token = token, userId = userId, userName = name, lastfm = null,
                askLastfm = same && token.startsWith(DEVICE_TOKEN) && (it.askLastfm || it.lastfm?.enabled == true),
            )
        }
        sender.reconnect(before.token)
        before.token?.let(::unlink)
        scope.launch { refresh() }
    }

    /** What the server knows about us: the name, the Last.fm switch, the subscription. */
    suspend fun refresh() {
        leave()
        val token = store.settings.value.token ?: return
        val me = sender.check(token).second ?: return
        store.settings.update {
            if (it.token != token) it else it.copy(userId = me.userId, userName = me.firstName ?: me.username, lastfm = me.lastfm)
        }
    }

    /** Returns an error text, or null if done. The switch lives on the server, so it can be turned in the bot as well. */
    suspend fun setLastfm(on: Boolean): Int? {
        val token = store.settings.value.token ?: return R.string.error_server
        val reply = withContext(Dispatchers.IO) { UrlHttp(BuildConfig.API_URL).send("POST", "/lastfm", token, json.encodeToString(LastfmBody(on))) }
        val state = runCatching { json.decodeFromString<LastfmReply>(reply.body).lastfm }.getOrNull()
        if (reply.ok && state != null) {
            store.settings.update { it.copy(lastfm = state, askLastfm = false) }
            return null
        }
        return when (reply.code) {
            0 -> R.string.error_network
            409 -> R.string.lastfm_not_linked
            else -> R.string.error_server
        }
    }

    fun declineLastfm() = store.settings.update { it.copy(askLastfm = false) }

    fun setLastfmFor(pkg: String, on: Boolean) = store.settings.update {
        it.copy(noLastfm = if (on) it.noLastfm - pkg else it.noLastfm + pkg)
    }

    /** A token of our own is of no use to anyone else, so the bot should forget this phone too. */
    private fun unlink(token: String) {
        if (!token.startsWith(DEVICE_TOKEN)) return
        store.leaving.update { it + token }
        scope.launch { leave() }
    }

    /** Keeps trying until the bot hears it: a phone unlinked offline must not stay there forever. */
    private suspend fun leave() {
        for (token in store.leaving.value) {
            val reply = withContext(Dispatchers.IO) { pairHttp.send("DELETE", "/device", token, null) }
            if (reply.ok || reply.code == 401) store.leaving.update { it - token }
        }
    }

    fun disconnect() {
        store.settings.value.token?.let { token ->
            sender.disconnect(token)
            unlink(token)
        }
        store.settings.update { it.copy(token = null, userId = null, userName = null, lastfm = null, askLastfm = false, games = false) }
        store.queue.update { emptyList() }
        KeepAlive.sync(this)
    }

    fun setPaused(paused: Boolean) = store.settings.update { it.copy(paused = paused) }
}

/** Tokens given out by pairing; the ones people paste start with stu_. */
const val DEVICE_TOKEN = "spd_"

val android.content.Context.app: App get() = applicationContext as App
