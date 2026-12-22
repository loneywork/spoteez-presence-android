package cc.spoteez.presence

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.min

enum class Problem { OFFLINE, SERVER, BAD_TOKEN, LASTFM, SUBSCRIBE }

/** Delivers the current status (only the latest one matters) and the queue of finished listens. */
class Sender(
    private val token: () -> String?,
    private val rules: () -> Rules,
    private val queue: Saved<List<QueuedListen>>,
    private val delivered: Saved<List<Delivered>>,
    private val http: Http,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val wallSec: () -> Long,
    private val onLastfm: (PhoneLastfm) -> Unit = {},
    /** Keeps the processor from falling asleep for so many milliseconds; 0 lets it. */
    private val stayAwake: (Long) -> Unit = {},
) {
    private sealed interface Status {
        data class Playing(val action: Action.NowPlaying, val at: Long) : Status
        data class Clear(val track: Track?) : Status
    }

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var status: Status? = null
    /** What is on right now, to be told again to another account. */
    private var playing: Status.Playing? = null

    private val problems = MutableStateFlow<Set<Problem>>(emptySet())
    val problem: StateFlow<Set<Problem>> = problems.asStateFlow()

    fun start() = scope.launch {
        var failures = 0
        while (true) {
            wake.tryReceive()
            if (status != null || queue.value.isNotEmpty()) stayAwake(AWAKE_MS)
            val done = deliver()
            failures = if (done) 0 else failures + 1
            // The first retries come soon, so they are worth staying awake for; after that the next event will do.
            if (done || failures > AWAKE_RETRIES) stayAwake(0)
            if (done) wake.receive() else withTimeoutOrNull(backoff(failures)) { wake.receive() }
        }
    }

    fun post(action: Action) {
        when (action) {
            is Action.NowPlaying -> {
                playing = Status.Playing(action, clock())
                status = playing
            }
            is Action.Clear -> {
                playing = null
                status = Status.Clear(action.track)
            }
            is Action.Listen -> queue.update { (it + QueuedListen(listen(action), action.track.pkg)).takeLast(QUEUE_MAX) }
            is Action.Ask -> return
        }
        wake.trySend(Unit)
    }

    /** Takes down what an earlier run of the app left on the server, unless something is playing again. */
    fun clearLeftover() {
        if (status == null && delivered.value.isNotEmpty()) {
            status = Status.Clear(null)
            wake.trySend(Unit)
        }
    }

    /** The network is back, or the settings have changed. */
    fun retry() {
        wake.trySend(Unit)
    }

    suspend fun check(token: String): Pair<Reply, Me?> {
        val reply = call("GET", "", token, null)
        val me = if (reply.ok) runCatching { json.decodeFromString<Me>(reply.body) }.getOrNull() else null
        if (me != null) {
            problems.value -= setOf(Problem.BAD_TOKEN, Problem.OFFLINE, Problem.SERVER)
            mark(Problem.SUBSCRIBE, !me.subscribed)
        }
        if (reply.code == 401 && token == token()) mark(Problem.BAD_TOKEN, true)
        return reply to me
    }

    private suspend fun deliver(): Boolean {
        val token = token() ?: return true
        val statusSent = deliverStatus(token)
        val listensSent = deliverQueue(token, video = true) and deliverQueue(token, video = false)
        return statusSent && listensSent
    }

    private suspend fun deliverStatus(token: String): Boolean {
        val s = status ?: return true
        val reply = when (s) {
            is Status.Playing -> {
                // Written down first: if the reply is lost, the status may still be there.
                delivered.update { (it - shown(s.action.track) + shown(s.action.track)).takeLast(ATTEMPTS) }
                val path = if (s.action.track.videoSource != null) "/video/now-playing" else "/now-playing"
                call("POST", path, token, json.encodeToString(nowPlaying(s.action, clock() - s.at, rules())))
            }
            is Status.Clear -> clear(token, delivered.value + listOfNotNull(s.track?.let(::shown)))
        }
        if (token != token()) {
            // Disconnected or given another token while the request was on its way.
            if (s is Status.Playing) clear(token, listOf(shown(s.action.track)))
            return token() == null || status == null
        }
        note(reply)
        if (reply.temporary) return false
        learn(reply)
        // Kept until the person pastes a new token.
        if (reply.code == 401) return true
        if (reply.ok) delivered.update { if (s is Status.Playing) listOf(shown(s.action.track)) else emptyList() }
        if (status === s) status = null
        return true
    }

    /** The server keeps one status per person, so make sure it is ours and not the computer's. */
    private suspend fun clear(token: String, ours: List<Delivered>): Reply {
        val me = call("GET", "", token, null)
        val now = runCatching { json.decodeFromString<Me>(me.body).nowPlaying }.getOrNull()
        return if (me.ok && now != null && ours.any { isOurs(now, it) }) call("DELETE", "/now-playing", token, null) else me
    }

    /** A new token has a status of its own on the server, so the one put up with the old token must go. */
    fun reconnect(oldToken: String?) {
        if (oldToken != null) takeDown(oldToken)
        status = status ?: playing
        wake.trySend(Unit)
    }

    /** Forgets everything. Unlinking a phone takes its status down on the server, a pasted token does it here. */
    fun disconnect(token: String) {
        if (token.startsWith(DEVICE_TOKEN)) delivered.update { emptyList() } else takeDown(token)
        status = null
        playing = null
        problems.value = emptySet()
    }

    private fun takeDown(token: String) {
        val ours = delivered.value
        delivered.update { emptyList() }
        if (ours.isNotEmpty()) scope.launch { clear(token, ours) }
    }

    private suspend fun deliverQueue(token: String, video: Boolean): Boolean {
        while (true) {
            val rules = rules()
            if (rules.paused || token != token() || (!video && rules.holdMusic)) return true
            val oldest = wallSec() - LISTEN_MAX_AGE_SEC
            queue.update { q -> q.filter { it.listen.playedAt > oldest && it.allowed(rules) } }
            val batch = queue.value.filter { it.video == video }.take(BATCH)
            if (batch.isEmpty()) {
                if (!video) mark(Problem.LASTFM, false)
                return true
            }
            val path = if (video) "/video/listens" else "/listens"
            val reply = call("POST", path, token, json.encodeToString(ListensBody(batch.map { forLastfm(it, rules) })))
            note(reply)
            if (reply.temporary) return false
            learn(reply)
            // Keep the listens: they can be sent once the person fixes the token or Last.fm access.
            if (reply.code == 401 || reply.code == 409) return true
            if (reply.ok) {
                val needed = runCatching { json.decodeFromString<ListensReply>(reply.body).subscriptionRequired }.getOrDefault(false)
                mark(Problem.SUBSCRIBE, needed)
            }
            queue.update { it - batch.toSet() }
            // A long queue must not hold back what is playing right now.
            if (!deliverStatus(token)) return false
        }
    }

    private fun learn(reply: Reply) {
        if (reply.ok) runCatching { json.decodeFromString<PhoneReply>(reply.body).lastfm }.getOrNull()?.let(onLastfm)
    }

    private fun note(reply: Reply) {
        mark(Problem.OFFLINE, reply.code == 0)
        mark(Problem.SERVER, reply.temporary && reply.code != 0)
        if (reply.ok) mark(Problem.BAD_TOKEN, false)
        if (reply.code == 401) mark(Problem.BAD_TOKEN, true)
        if (reply.code == 409) mark(Problem.LASTFM, true)
    }

    private fun mark(p: Problem, on: Boolean) {
        problems.value = if (on) problems.value + p else problems.value - p
    }

    private suspend fun call(method: String, path: String, token: String, body: String?) =
        withContext(io) { http.send(method, path, token, body) }

    companion object {
        const val QUEUE_MAX = 1000
        const val BATCH = 50
        private const val AWAKE_MS = 60_000L
        private const val AWAKE_RETRIES = 3
        private const val ATTEMPTS = 5
        const val LISTEN_MAX_AGE_SEC = 14 * 86_400L - 600
        private const val MAX_SEC = 3600L

        fun backoff(failures: Int): Long = min(5_000L shl min(failures - 1, 7), 600_000L)

        /** [late] is how long the status has been waiting to be sent. */
        fun nowPlaying(a: Action.NowPlaying, late: Long, rules: Rules = Rules()): NowPlayingBody {
            val t = a.track
            // Videos live on the server's own 5-minute lease; we renew it while they play.
            val duration = t.durationMs?.div(1000)?.takeIf { t.videoSource == null && it in 1..MAX_SEC }
            val position = a.positionMs?.takeIf { duration != null }?.let { ((it + late) / 1000).coerceIn(0, duration!!) }
            return NowPlayingBody(
                t.artist, t.title, t.album, t.cover, t.videoSource, duration?.toInt(), position?.toInt(), t.source,
                lastfm = t.videoSource == null && rules.toLastfm(t.pkg, t.source),
            )
        }

        fun forLastfm(q: QueuedListen, rules: Rules): ListenBody {
            val on = !q.video && rules.toLastfm(q.pkg, q.listen.app ?: q.pkg)
            return q.listen.copy(lastfm = on, onlyLastfm = on && !rules.musicHistory)
        }

        fun shown(t: Track) = Delivered(t.artist, t.title, t.videoSource)

        /** The server tidies up Twitch and KinoPub titles, so those are compared by author only. */
        fun isOurs(now: ServerTrack, ours: Delivered) = now.artist == ours.artist &&
            (now.track == ours.title || ours.videoSource == "TWITCH" || ours.videoSource == "KINOPUB")

        fun listen(a: Action.Listen) =
            ListenBody(a.track.artist, a.track.title, a.playedAtSec, a.track.album, a.track.cover, a.track.videoSource, a.track.source)
    }
}
