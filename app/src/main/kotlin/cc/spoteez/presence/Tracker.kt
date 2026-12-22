package cc.spoteez.presence

import kotlin.math.abs
import kotlin.math.min

enum class Play { PLAYING, BUFFERING, PAUSED }

/** One media session as Android reports it at a given moment. */
data class Session(
    val id: String,
    val pkg: String,
    val title: String?,
    val artist: String?,
    val album: String? = null,
    val cover: String? = null,
    val durationMs: Long? = null,
    val positionMs: Long? = null,
    val speed: Float = 1f,
    val play: Play,
    val ad: Boolean = false,
    val remote: Boolean = false,
    val mediaId: String? = null,
    val domain: String? = null,
)

data class Track(
    val pkg: String,
    val artist: String,
    val title: String,
    val album: String? = null,
    val cover: String? = null,
    /** null for music. */
    val videoSource: String? = null,
    val durationMs: Long? = null,
)

sealed interface Action {
    data class NowPlaying(val track: Track, val positionMs: Long?) : Action
    data class Clear(val track: Track) : Action
    data class Listen(val track: Track, val playedAtSec: Long) : Action
    data class Ask(val pkg: String) : Action
}

data class Rules(
    val modes: Map<String, AppMode> = emptyMap(),
    val asked: Set<String> = emptySet(),
    val paused: Boolean = false,
    val musicHistory: Boolean = false,
    val browsers: Set<String> = Apps.browsers,
) {
    /** null: not decided yet, so nothing is sent. */
    fun mode(pkg: String): AppMode? = (modes[pkg] ?: Apps.defaultMode(pkg))?.let { saved ->
        saved.takeIf { it in Apps.choices(pkg, browsers) } ?: Apps.defaultMode(pkg)
    }
}

/**
 * Turns media session snapshots into what the bot should be told.
 * Knows nothing about Android: call [update] on every change and again after the returned delay.
 */
class Tracker {
    class Result(val actions: List<Action>, val wakeInMs: Long?)

    private class Current(val key: String, var track: Track, val startedAtSec: Long, val createdAt: Long) {
        var listenedMs = 0L
        var playing = false
        var tickAt = createdAt
        var positionMs: Long? = null
        var sentAt: Long? = null
        var sentDuration = false
        var counted = false
        var stoppedAt: Long? = null
    }

    private var current: Current? = null
    private var shown: Track? = null
    private var idleSince: Long? = null
    private val playingSince = HashMap<String, Long>()
    private val unknownMs = HashMap<String, Long>()
    private var unknownTick: Long? = null
    private var unknownPlaying = emptySet<String>()

    val nowPlaying: Track? get() = current?.takeIf { it.playing }?.track

    /** [now] is a monotonic clock that keeps counting in deep sleep, [wallSec] is unix time. */
    fun update(sessions: List<Session>, rules: Rules, now: Long, wallSec: Long): Result {
        val actions = ArrayList<Action>()
        val wakes = ArrayList<Long>()

        askAboutUnknown(sessions, rules, now, actions, wakes)

        val live = sessions.filter { it.play != Play.PAUSED }
        playingSince.keys.retainAll(live.mapTo(HashSet()) { it.id })
        live.forEach { playingSince.putIfAbsent(it.id, now) }

        val candidates = if (rules.paused) emptyList() else live.mapNotNull { s -> resolve(s, rules)?.let { s to it } }
        val best = candidates.maxByOrNull { playingSince.getValue(it.first.id) }

        val sinceTick = current?.let { now - it.tickAt } ?: 0
        current?.let { c ->
            // We wake up at least every RENEW_MS, so a longer gap means the process was frozen.
            if (c.playing) c.listenedMs += min(sinceTick, RENEW_MS + 60_000)
            c.tickAt = now
        }

        if (best == null) {
            current?.let {
                it.playing = false
                if (it.stoppedAt == null) it.stoppedAt = now
            }
            clearWhenIdle(now, if (rules.paused) 0 else IDLE_MS, actions, wakes)
            return Result(actions, wakes.minOrNull())
        }

        val (session, track) = best
        val key = "${track.videoSource.orEmpty()}\u0000${track.pkg}\u0000${track.artist}\u0000${track.title}".lowercase()
        var c = current
        if (c == null || c.key != key || restarted(c, session) || (c.stoppedAt?.let { now - it > FORGET_MS } == true)) {
            val offset = if (track.videoSource == null) (session.positionMs ?: 0) / 1000 else 0
            c = Current(key, track, wallSec - offset, now)
            current = c
        }
        c.track = track

        val seeked = c.playing && session.play == Play.PLAYING && track.videoSource == null &&
            seeked(c.positionMs, session, sinceTick)
        val resumed = c.stoppedAt != null
        c.stoppedAt = null
        c.playing = session.play == Play.PLAYING
        c.positionMs = session.positionMs
        idleSince = null

        if (!c.playing) {
            // Buffering keeps the status but does not count as listening.
            wakes += BUFFER_CHECK_MS
            return Result(actions, wakes.min())
        }

        val sentAt = c.sentAt
        val settleIn = SETTLE_MS - (now - c.createdAt)
        val durationArrived = track.videoSource == null && track.durationMs != null && !c.sentDuration
        if (settleIn > 0) {
            wakes += settleIn
        } else if (sentAt == null || resumed || seeked || durationArrived || now - sentAt >= RENEW_MS || shown != track) {
            actions += Action.NowPlaying(track, session.positionMs)
            c.sentAt = now
            c.sentDuration = track.durationMs != null
            shown = track
        }
        c.sentAt?.let { wakes += RENEW_MS - (now - it) }

        val duration = track.durationMs
        val counts = track.videoSource != null || rules.musicHistory
        if (counts && !c.counted && (duration == null || duration >= MIN_TRACK_MS)) {
            val need = if (duration == null) MAX_NEED_MS else min(duration / 2, MAX_NEED_MS)
            if (c.listenedMs >= need) {
                c.counted = true
                actions += Action.Listen(track, c.startedAtSec)
            } else {
                wakes += need - c.listenedMs
            }
        }
        return Result(actions, wakes.minOrNull()?.coerceAtLeast(50))
    }

    private fun clearWhenIdle(now: Long, delay: Long, actions: MutableList<Action>, wakes: MutableList<Long>) {
        val track = shown ?: return
        val since = idleSince ?: now.also { idleSince = it }
        if (now - since >= delay) {
            actions += Action.Clear(track)
            shown = null
            idleSince = null
            current?.sentAt = null
        } else {
            wakes += delay - (now - since)
        }
    }

    private fun askAboutUnknown(
        sessions: List<Session>, rules: Rules, now: Long, actions: MutableList<Action>, wakes: MutableList<Long>,
    ) {
        val dt = unknownTick?.let { now - it } ?: 0
        unknownPlaying.forEach { unknownMs[it] = (unknownMs[it] ?: 0) + dt }
        unknownTick = now
        unknownPlaying = if (rules.paused) emptySet() else sessions.filter {
            it.play == Play.PLAYING && !it.remote && !it.title.isNullOrBlank() &&
                rules.mode(it.pkg) == null && it.pkg !in rules.asked
        }.mapTo(HashSet()) { it.pkg }
        for (pkg in unknownPlaying.toList()) {
            val left = ASK_AFTER_MS - (unknownMs[pkg] ?: 0)
            if (left > 0) {
                wakes += left
            } else {
                actions += Action.Ask(pkg)
                unknownMs.remove(pkg)
                unknownPlaying = unknownPlaying - pkg
            }
        }
    }

    private fun restarted(c: Current, s: Session): Boolean {
        val before = c.positionMs ?: return false
        val after = s.positionMs ?: return false
        return c.counted && after < 5_000 && before > 30_000
    }

    private fun seeked(before: Long?, s: Session, dt: Long): Boolean {
        val after = s.positionMs ?: return false
        return before != null && abs(after - before - (dt * s.speed).toLong()) > 5_000
    }

    companion object {
        const val SETTLE_MS = 2_000L
        const val IDLE_MS = 3_000L
        const val RENEW_MS = 240_000L
        const val ASK_AFTER_MS = 30_000L
        const val MIN_TRACK_MS = 30_000L
        const val MAX_NEED_MS = 240_000L
        const val FORGET_MS = 30 * 60_000L
        const val BUFFER_CHECK_MS = 30_000L

        private fun clean(s: String?) = s?.replace(Regex("\\s+"), " ")?.trim()?.take(256)?.trim()?.ifEmpty { null }

        fun resolve(s: Session, rules: Rules): Track? {
            if (s.ad || s.remote) return null
            val title = clean(s.title) ?: return null
            var artist = clean(s.artist?.removeSuffix(" - Topic"))
            val video = when (rules.mode(s.pkg)) {
                AppMode.MUSIC -> null
                AppMode.VIDEO -> Apps.videoSource(s.pkg)
                AppMode.BROWSER -> {
                    // Private tabs come without an author.
                    if (artist == null) return null
                    val site = Apps.site(s.domain)
                    // Chrome puts the site's address there when the page names no author.
                    if (artist.equals(s.domain?.trim(), ignoreCase = true)) artist = null
                    when (site) {
                        Apps.Site.Music -> null
                        is Apps.Site.Video -> site.source
                        null -> return null
                    }
                }
                AppMode.OFF, null -> return null
            }
            if (video == null && (artist == null || s.mediaId?.startsWith("spotify:episode:") == true)) return null
            return Track(
                pkg = s.pkg,
                artist = artist ?: video!!,
                title = title,
                album = clean(s.album),
                cover = Apps.publicCover(s.cover),
                videoSource = video,
                durationMs = s.durationMs?.takeIf { it > 0 },
            )
        }
    }
}
