package cc.spoteez.presence

import kotlinx.serialization.Serializable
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
    /** When the player last changed its state, on the same clock as Tracker.update. */
    val changedAt: Long? = null,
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
    /** The package, or the site when it plays in a browser. */
    val source: String = pkg,
)

data class Silent(val pkg: String, val why: Why) {
    enum class Why { NOT_CHOSEN, OFF, SITE, CAST }
}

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
    val lastfm: Boolean = false,
    val noLastfm: Set<String> = emptySet(),
    /** Whether Last.fm is on is not known yet: songs are kept on the phone until it is. */
    val holdMusic: Boolean = false,
) {
    /** [source] is the site when [pkg] is a browser. */
    fun toLastfm(pkg: String, source: String = pkg) = lastfm && allowsLastfm(pkg, source)

    private fun allowsLastfm(pkg: String, source: String) = pkg !in noLastfm && source !in noLastfm

    /** Finished songs are sent for the bot's own history or to be passed on to Last.fm. */
    fun keepsMusic(pkg: String, source: String = pkg) =
        musicHistory || toLastfm(pkg, source) || (holdMusic && allowsLastfm(pkg, source))

    /** null: not decided yet, so nothing is sent. */
    fun mode(pkg: String): AppMode? = (modes[pkg] ?: Apps.defaultMode(pkg))?.let { saved ->
        saved.takeIf { it in Apps.choices(pkg, browsers) } ?: Apps.defaultMode(pkg)
    }
}

/** A listen that has already been counted; survives the death of the process. */
@Serializable
data class Counted(val key: String, val startedAtSec: Long)

/**
 * Turns media session snapshots into what the bot should be told.
 * Knows nothing about Android: call [update] on every change and again after the returned delay.
 */
class Tracker(counted: List<Counted> = emptyList()) {
    class Result(val actions: List<Action>, val wakeInMs: Long?)

    private class Current(val key: String, var track: Track, var startedAtSec: Long, val createdAt: Long) {
        var session = ""
        var listenedMs = 0L
        var playing = false
        var tickAt = createdAt
        var positionMs: Long? = null
        var speed = 1f
        var sentAt: Long? = null
        var sentPositionMs: Long? = null
        var sentDurationMs: Long? = null
        var settled = false
        var counted = false
        var stoppedAt: Long? = null
        var bufferingSince: Long? = null
    }

    private var current: Current? = null
    /** Tracks played lately, so that a short detour does not lose or repeat a listen. */
    private val recent = ArrayDeque<Current>()
    private val countedBefore = ArrayDeque(counted)
    private var shown: Track? = null
    private var idleSince: Long? = null
    private var dueAt = Long.MAX_VALUE
    private val playingSince = HashMap<String, Long>()
    private val unknownMs = HashMap<String, Long>()
    private var unknownTick: Long? = null
    private var unknownPlaying = emptySet<String>()

    val nowPlaying: Track? get() = current?.takeIf { it.playing }?.track
    val counted: List<Counted> get() = countedBefore.toList()

    /** [now] is a monotonic clock that keeps counting in deep sleep, [wallSec] is unix time. */
    fun update(sessions: List<Session>, rules: Rules, now: Long, wallSec: Long): Result {
        val result = look(sessions, rules, now, wallSec)
        dueAt = result.wakeInMs?.let { now + it } ?: Long.MAX_VALUE
        return result
    }

    private fun look(sessions: List<Session>, rules: Rules, now: Long, wallSec: Long): Result {
        val actions = ArrayList<Action>()
        val wakes = ArrayList<Long>()

        askAboutUnknown(sessions, rules, now, actions, wakes)

        val live = sessions.filter { it.play != Play.PAUSED }
        playingSince.keys.retainAll(live.mapTo(HashSet()) { it.id })
        live.forEach { playingSince.putIfAbsent(it.id, now) }
        val candidates = if (rules.paused) emptyList() else live.mapNotNull { s -> resolve(s, rules)?.let { s to it } }

        val before = current
        if (before != null) {
            count(before, sessions, rules, now)
            if (reached(before, rules)) actions += listen(before)
        }

        // A stalled player yields to one that really plays, but not for a hiccup.
        val best = candidates.maxWithOrNull(
            compareBy<Pair<Session, Track>> { (s, t) -> s.play == Play.PLAYING || stillLoading(s, t, now) }
                .thenBy { playingSince.getValue(it.first.id) },
        )

        if (best == null) {
            before?.stop(now)
            clearWhenIdle(now, if (rules.paused) 0 else IDLE_MS, actions, wakes)
            return Result(actions, wakes.minOrNull())
        }

        val (session, track) = best
        val c = pick(session, track, now, wallSec)
        if (c !== before) before?.stop(now)
        current = c
        c.track = track
        c.session = session.id

        val resumed = c.stoppedAt != null
        c.stoppedAt = null
        c.playing = session.play == Play.PLAYING
        c.positionMs = session.positionMs
        c.speed = session.speed
        c.tickAt = now

        if (!c.playing) {
            // Buffering keeps the status but does not count as listening.
            val since = c.bufferingSince ?: now.also { c.bufferingSince = it }
            wakes += if (now - since < HICCUP_MS) HICCUP_MS - (now - since) else BUFFER_CHECK_MS
            // But not the status of something else that has already stopped.
            if (shown?.let(::key) == c.key) idleSince = null else clearWhenIdle(now, IDLE_MS, actions, wakes)
            return Result(actions, wakes.min())
        }
        c.bufferingSince = null
        idleSince = null

        val music = track.videoSource == null
        if (music && !c.settled) {
            // Players often announce the new title before they reset the position.
            // Live streams report hours or a clock there, which says nothing about when the person tuned in.
            val at = session.positionMs
            if (at != null && track.durationMs != null && at <= track.durationMs) c.startedAtSec = wallSec - at / 1000
        }
        val settleIn = SETTLE_MS - (now - c.createdAt)
        if (settleIn > 0) {
            wakes += settleIn
        } else {
            c.settled = true
            val sentAt = c.sentAt
            val drifted = music && sentAt != null && drifted(c.sentPositionMs, session, now - sentAt)
            val lengthChanged = music && sentAt != null && track.durationMs != null && track.durationMs != c.sentDurationMs &&
                (c.sentDurationMs == null || now - sentAt >= LENGTH_RESEND_MS)
            if (sentAt == null || resumed || drifted || lengthChanged || now - sentAt >= RENEW_MS || !sameStatus(shown, track)) {
                actions += Action.NowPlaying(track, session.positionMs)
                c.sentAt = now
                c.sentPositionMs = session.positionMs
                c.sentDurationMs = track.durationMs
                shown = track
            }
        }
        c.sentAt?.let { wakes += RENEW_MS - (now - it) }
        needed(c, rules)?.let { need -> wakes += ((need - c.listenedMs) / speed(session)).toLong() }
        return Result(actions, wakes.minOrNull()?.coerceAtLeast(50))
    }

    private fun Current.stop(now: Long) {
        playing = false
        bufferingSince = null
        if (stoppedAt == null) stoppedAt = now
    }

    /** Adds the time since the last look, up to the moment the player really stopped. */
    private fun count(c: Current, sessions: List<Session>, rules: Rules, now: Long) {
        if (c.playing) {
            val s = sessions.firstOrNull { it.id == c.session }
            val same = s != null && s.play == Play.PLAYING && resolve(s, rules)?.let(::key) == c.key
            val until = when {
                same -> now
                // The process was frozen and slept through the change: the new track has been on for a while.
                s?.play == Play.PLAYING && now - dueAt > LATE_MS -> (now - (s.positionMs ?: 0)).coerceIn(c.tickAt, now)
                else -> s?.changedAt?.takeIf { it in c.tickAt..now } ?: now
            }
            // We wake up at least every RENEW_MS, so a longer gap means the process was frozen.
            val heard = (min(until - c.tickAt, RENEW_MS + 60_000) * speed(c.speed)).toLong()
            c.listenedMs += heard
            c.positionMs = c.positionMs?.plus(heard)
        }
        c.tickAt = now
    }

    /** How much must be heard, or null if this track is not to be counted (any more). */
    private fun needed(c: Current, rules: Rules): Long? {
        val duration = c.track.durationMs
        if (c.counted || (c.track.videoSource == null && !rules.keepsMusic(c.track.pkg, c.track.source))) return null
        if (duration != null && duration < MIN_TRACK_MS) return null
        return if (duration == null) MAX_NEED_MS else min(duration / 2, MAX_NEED_MS)
    }

    private fun reached(c: Current, rules: Rules) =
        rules.mode(c.track.pkg).let { it != null && it != AppMode.OFF } && needed(c, rules)?.let { c.listenedMs >= it } == true

    private fun listen(c: Current): Action {
        c.counted = true
        countedBefore.addLast(Counted(c.key, c.startedAtSec))
        while (countedBefore.size > REMEMBER) countedBefore.removeFirst()
        return Action.Listen(c.track, c.startedAtSec)
    }

    private fun pick(s: Session, track: Track, now: Long, wallSec: Long): Current {
        val key = key(track)
        val video = track.videoSource != null
        val forget = if (video) FORGET_VIDEO_MS else FORGET_MS
        val known = recent.firstOrNull { it.key == key }
        if (known != null) {
            val fresh = known.stoppedAt?.let { now - it <= forget } ?: true
            recent.remove(known)
            if (fresh && !restarted(known, s, track)) return known.also(recent::addLast)
        }
        val c = Current(key, track, wallSec, now)
        if (known == null) {
            val earlier = countedBefore.lastOrNull { it.key == key && wallSec - it.startedAtSec <= forget / 1000 }
            c.counted = earlier != null && (video || (s.positionMs ?: 0) > RESTART_MS)
        }
        recent.addLast(c)
        while (recent.size > REMEMBER) recent.removeFirst()
        return c
    }

    private fun restarted(c: Current, s: Session, track: Track): Boolean {
        val interrupted = c !== current
        if (!c.counted && !interrupted) return false
        val after = s.positionMs
        val before = c.positionMs
        // Without positions, a counted song that comes back after another one is a new listen.
        if (after == null || before == null) return track.videoSource == null && c.counted && interrupted
        if (after >= RESTART_MS) return false
        val duration = track.durationMs
        // An ad inside a video may also jump to zero, so a video has to be watched to the end first.
        if (track.videoSource != null) return c.counted && duration != null && before > duration * 9 / 10
        if (interrupted) return before > RESTART_MS
        return before > MIN_TRACK_MS || (duration != null && before > duration * 8 / 10)
    }

    private fun stillLoading(s: Session, t: Track, now: Long): Boolean {
        val c = current ?: return false
        return s.id == c.session && key(t) == c.key && now - (c.bufferingSince ?: now) < HICCUP_MS
    }

    private fun drifted(sent: Long?, s: Session, dt: Long): Boolean {
        val at = s.positionMs ?: return false
        return sent != null && abs(at - sent - (dt * s.speed).toLong()) > 5_000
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

    companion object {
        const val SETTLE_MS = 2_000L
        const val IDLE_MS = 3_000L
        const val RENEW_MS = 240_000L
        const val ASK_AFTER_MS = 30_000L
        const val MIN_TRACK_MS = 30_000L
        const val MAX_NEED_MS = 240_000L
        const val FORGET_MS = 30 * 60_000L
        const val FORGET_VIDEO_MS = 6 * 3_600_000L
        const val RESTART_MS = 5_000L
        const val HICCUP_MS = 5_000L
        const val LATE_MS = 10_000L
        const val LENGTH_RESEND_MS = 60_000L
        const val REMEMBER = 10
        const val BUFFER_CHECK_MS = 30_000L

        private fun key(t: Track) =
            "${t.videoSource.orEmpty()}\u0000${t.pkg}\u0000${t.artist}\u0000${t.title}".lowercase()

        private fun speed(s: Session) = speed(s.speed)
        private fun speed(value: Float) = if (value > 0) value.coerceIn(0.25f, 4f) else 1f

        /** A live stream grows longer all the time, so the length is looked at separately. */
        private fun sameStatus(a: Track?, b: Track) = a?.copy(durationMs = null) == b.copy(durationMs = null)

        /** The same spaces the server collapses, or our own status would come back looking like someone else's. */
        private val spaces = Regex("[\\s\\u001c-\\u001f\\u0085\\p{Z}]+")

        private fun clean(s: String?) = s?.replace(spaces, " ")?.trim()?.take(256)
            ?.let { if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it }?.trim()?.ifEmpty { null }

        /** Something is on, but the bot will not hear about it. */
        fun silent(sessions: List<Session>, rules: Rules): Silent? {
            val s = sessions.firstOrNull { it.play == Play.PLAYING && !it.title.isNullOrBlank() } ?: return null
            if (s.ad || resolve(s, rules) != null) return null
            val why = when (rules.mode(s.pkg)) {
                null -> Silent.Why.NOT_CHOSEN
                AppMode.OFF -> Silent.Why.OFF
                AppMode.BROWSER -> if (s.remote) Silent.Why.CAST else Silent.Why.SITE
                else -> if (s.remote) Silent.Why.CAST else return null
            }
            return Silent(s.pkg, why)
        }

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
                source = Apps.source(s.pkg, s.domain, rules.browsers),
            )
        }
    }
}
