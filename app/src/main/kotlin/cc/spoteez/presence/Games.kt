package cc.spoteez.presence

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.PowerManager
import android.os.Process
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class Game(val pkg: String, val name: String, val startedAtSec: Long)

/** Which app is in front, told by the system's usage events fed in the order they happened. */
class Foreground {
    private val open = LinkedHashMap<Pair<String, String>, Long>()

    fun resumed(pkg: String, activity: String, atMs: Long) {
        open.remove(pkg to activity)
        open[pkg to activity] = atMs
    }

    fun stopped(pkg: String, activity: String) {
        open.remove(pkg to activity)
    }

    fun clear() = open.clear()

    /** The package in front and since when. */
    fun top(): Pair<String, Long>? = open.entries.lastOrNull()?.let { it.key.first to it.value }
}

/** Tells the server what is being played: at once on a change, then as often as it asks. */
class GameReporter(private val http: Http, private val io: CoroutineDispatcher, private val clock: () -> Long) {
    private var token: String? = null
    private var reported: String? = null
    private var sentAt = 0L

    /** Null if nothing had to be sent. */
    suspend fun tell(token: String, game: Game?): Reply? {
        if (token != this.token) {
            this.token = token
            reported = null
        }
        if (game?.pkg == reported && (game == null || clock() - sentAt < BEAT_MS)) return null
        val body = json.encodeToString(HeartbeatBody(game?.let { GameBody(it.pkg, it.name.take(128)) }, game?.startedAtSec))
        val reply = withContext(io) { http.send("POST", "/heartbeat", token, body) }
        if (reply.ok) {
            reported = game?.pkg
            sentAt = clock()
        }
        return reply
    }

    companion object {
        const val BEAT_MS = 30_000L
    }
}

/** Looks at the app in front while the screen is on and games are to be shown. */
class GameWatcher(private val app: App, private val reporter: GameReporter, private val scope: CoroutineScope, private val io: CoroutineDispatcher) {
    private val foreground = Foreground()
    private var readTo = 0L
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val playing = MutableStateFlow<Game?>(null)
    private val refused = MutableStateFlow(false)
    val game = playing.asStateFlow()
    private val shown = MutableStateFlow<String?>(null)
    /** Looking at our app means leaving the game, so it names the one the server has last accepted. */
    val lastShown = shown.asStateFlow()
    /** The server wants a channel subscription before it shows games. */
    val needsSubscription = refused.asStateFlow()

    fun start() {
        val screen = IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = poke()
        }, screen)
        scope.launch { app.store.settings.flow.collect { poke() } }
        scope.launch {
            val power = app.getSystemService(PowerManager::class.java)
            while (true) {
                val s = app.store.settings.value
                val token = s.token?.takeIf { it.startsWith(DEVICE_TOKEN) }
                val watching = token != null && s.games && !s.paused && power.isInteractive && allowed(app)
                playing.value = if (watching) withContext(io) { look() } else null
                if (token != null) {
                    val reply = reporter.tell(token, playing.value)
                    if (reply != null && !reply.temporary) refused.value = reply.code == 403
                    if (reply?.ok == true) playing.value?.let { shown.value = it.name }
                } else {
                    shown.value = null
                }
                // With the screen off or games off there is nothing to look for until something changes.
                if (watching) withTimeoutOrNull(LOOK_MS) { wake.receive() } else withTimeoutOrNull(IDLE_MS) { wake.receive() }
            }
        }
    }

    fun poke() {
        wake.trySend(Unit)
    }

    private fun look(): Game? {
        val now = System.currentTimeMillis()
        // Events may be written a little late, so the last seconds are read again.
        val from = if (readTo == 0L || readTo > now) now - FIRST_LOOK_MS else readTo - OVERLAP_MS
        val events = app.getSystemService(UsageStatsManager::class.java).queryEvents(from, now) ?: return null
        val event = UsageEvents.Event()
        while (events.getNextEvent(event)) {
            when (event.eventType) {
                RESUMED -> foreground.resumed(event.packageName, event.className.orEmpty(), event.timeStamp)
                STOPPED -> foreground.stopped(event.packageName, event.className.orEmpty())
                SCREEN_OFF, SHUTDOWN -> foreground.clear()
            }
        }
        readTo = now
        val (pkg, since) = foreground.top() ?: return null
        if (!isGame(pkg)) return null
        return Game(pkg, app.appLabel(pkg), since / 1000)
    }

    private fun isGame(pkg: String): Boolean = runCatching {
        val info = app.packageManager.getApplicationInfo(pkg, 0)
        @Suppress("DEPRECATION")
        val old = info.flags and ApplicationInfo.FLAG_IS_GAME != 0
        info.category == ApplicationInfo.CATEGORY_GAME || old
    }.getOrDefault(false)

    companion object {
        private const val LOOK_MS = 10_000L
        /** A retry for what could not be sent, and for access granted in the settings. */
        private const val IDLE_MS = 60_000L
        private const val FIRST_LOOK_MS = 6 * 3_600_000L
        private const val OVERLAP_MS = 10_000L

        // UsageEvents.Event constants; some got their names only in later Android versions.
        private const val RESUMED = 1
        private const val SCREEN_OFF = 16
        private const val STOPPED = 23
        private const val SHUTDOWN = 26

        /** "Usage access" in the system settings. */
        fun allowed(context: Context): Boolean {
            val ops = context.getSystemService(AppOpsManager::class.java)
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            }
            return mode == AppOpsManager.MODE_ALLOWED
        }
    }
}
