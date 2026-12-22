package cc.spoteez.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val YT = "com.google.android.youtube"
private const val YTM = "com.google.android.apps.youtube.music"
private const val SPOTIFY = "com.spotify.music"
private const val CHROME = "com.android.chrome"

class TrackerTest {
    private var tracker = Tracker()
    private var now = 1_000_000L
    private var rules = Rules()
    private var sessions = emptyList<Session>()
    private val log = ArrayList<Action>()

    private fun set(vararg s: Session) {
        sessions = s.toList()
        step()
    }

    private fun step(): Long? {
        val r = tracker.update(sessions, rules, now, now / 1000)
        log += r.actions
        return r.wakeInMs
    }

    /** Lets time pass exactly the way the app does: sleeping until the wake-up the tracker asked for. */
    private fun run(ms: Long) {
        val end = now + ms
        while (true) {
            val wake = step()
            if (wake == null || now + wake > end) break
            now += wake
            advance(wake)
        }
        advance(end - now)
        now = end
        step()
    }

    private fun advance(ms: Long) {
        sessions = sessions.map {
            if (it.play == Play.PLAYING && it.positionMs != null) it.copy(positionMs = it.positionMs + (ms * it.speed).toLong()) else it
        }
    }

    private fun take(): List<Action> = log.toList().also { log.clear() }

    private fun video(title: String = "Обзор: новый телефон", play: Play = Play.PLAYING, duration: Long? = 600_000) =
        Session("yt", YT, title, "Канал", durationMs = duration, positionMs = 0, play = play)

    private fun song(title: String = "Кукушка", pos: Long = 0, play: Play = Play.PLAYING, pkg: String = SPOTIFY) =
        Session("song", pkg, title, "Кино", durationMs = 200_000, positionMs = pos, play = play)

    @Test fun youtubeIsVideoWithTheFullTitle() {
        set(video())
        run(3_000)
        val np = take().single() as Action.NowPlaying
        assertEquals("YOUTUBE", np.track.videoSource)
        assertEquals("Канал", np.track.artist)
        assertEquals("Обзор: новый телефон", np.track.title)
    }

    @Test fun youtubeMusicIsMusic() {
        set(song(pkg = YTM))
        run(3_000)
        assertNull((take().single() as Action.NowPlaying).track.videoSource)
    }

    @Test fun videoIsCountedAfterFourMinutesOrHalf() {
        set(video(duration = 200_000))
        run(99_000)
        assertTrue(take().none { it is Action.Listen })
        run(2_000)
        val listen = take().filterIsInstance<Action.Listen>().single()
        assertEquals(1_000L, listen.playedAtSec)

        set(video("Длинный", duration = 7_200_000))
        run(239_000)
        assertTrue(take().none { it is Action.Listen })
        run(2_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun shortVideoIsNotCounted() {
        set(video(duration = 20_000))
        run(400_000)
        assertTrue(take().none { it is Action.Listen })
    }

    @Test fun unknownDurationNeedsFourMinutes() {
        set(video(duration = null))
        run(230_000)
        assertTrue(take().none { it is Action.Listen })
        run(15_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun pausedTimeDoesNotCount() {
        set(video(duration = 200_000))
        run(60_000)
        set(video(play = Play.PAUSED, duration = 200_000))
        run(300_000)
        set(video(duration = 200_000))
        run(30_000)
        assertTrue(take().none { it is Action.Listen })
        run(12_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun musicHistoryIsOffByDefault() {
        set(song())
        run(150_000)
        assertTrue(take().none { it is Action.Listen })
        // Turned on in the middle of a song: that song counts as well.
        rules = Rules(musicHistory = true)
        set(song("Группа крови"))
        run(150_000)
        assertEquals(listOf("Кукушка", "Группа крови"), take().filterIsInstance<Action.Listen>().map { it.track.title })
    }

    @Test fun musicStartIsBackdatedByPosition() {
        rules = Rules(musicHistory = true)
        set(song(pos = 50_000))
        run(110_000)
        assertEquals(950L, take().filterIsInstance<Action.Listen>().single().playedAtSec)
    }

    @Test fun pauseClearsAfterAMomentAndTrackChangeDoesNot() {
        set(song())
        run(5_000)
        take()
        set(song(play = Play.PAUSED))
        run(1_000)
        assertTrue(take().isEmpty())
        set(song("Группа крови"))
        run(5_000)
        assertEquals("Группа крови", (take().single() as Action.NowPlaying).track.title)
        set(song("Группа крови", play = Play.PAUSED))
        run(4_000)
        assertEquals("Группа крови", (take().single() as Action.Clear).track.title)
        run(60_000)
        assertTrue(take().isEmpty())
    }

    @Test fun nothingIsClearedIfNothingWasSent() {
        set(song())
        run(1_000)
        set()
        run(60_000)
        assertTrue(take().isEmpty())
    }

    @Test fun statusIsRenewedEveryFourMinutes() {
        set(video(duration = 7_200_000))
        run(13 * 60_000)
        assertEquals(4, take().count { it is Action.NowPlaying })
    }

    @Test fun repeatedUpdatesDoNotResend() {
        set(song())
        run(3_000)
        repeat(50) { step() }
        assertEquals(1, take().size)
    }

    @Test fun seekInMusicResendsPosition() {
        set(song())
        run(10_000)
        take()
        set(song(pos = 100_000))
        assertEquals(100_000L, (take().single() as Action.NowPlaying).positionMs)
    }

    @Test fun doubleSpeedIsNotASeek() {
        set(song().copy(speed = 2f))
        run(3_000)
        take()
        run(20_000)
        assertTrue(take().isEmpty())
    }

    @Test fun flickeringMetadataIsSentOnce() {
        set(song("Старый"))
        now += 300
        set(song("Новый"))
        run(5_000)
        assertEquals("Новый", (take().single() as Action.NowPlaying).track.title)
    }

    @Test fun repeatedSongIsCountedTwice() {
        rules = Rules(musicHistory = true)
        set(song())
        run(199_000)
        set(song(pos = 0))
        run(110_000)
        assertEquals(2, take().count { it is Action.Listen })
    }

    @Test fun theLatestStartedPlayerWins() {
        set(song())
        run(5_000)
        set(sessions[0], video())
        run(5_000)
        assertEquals("YOUTUBE", (take().last() as Action.NowPlaying).track.videoSource)
        set(sessions[0], video(play = Play.PAUSED))
        run(5_000)
        assertNull((take().last() as Action.NowPlaying).track.videoSource)
    }

    @Test fun disabledAppIsNeverSent() {
        rules = Rules(modes = mapOf(YT to AppMode.OFF))
        set(video())
        run(600_000)
        assertTrue(take().isEmpty())
    }

    @Test fun turningAnAppOffClearsItsStatus() {
        set(video())
        run(5_000)
        take()
        rules = Rules(modes = mapOf(YT to AppMode.OFF))
        run(5_000)
        assertTrue(take().single() is Action.Clear)
    }

    @Test fun pauseSwitchClearsAtOnce() {
        set(video())
        run(5_000)
        take()
        rules = Rules(paused = true)
        step()
        assertTrue(take().single() is Action.Clear)
    }

    @Test fun unknownAppIsAskedOnceAfterHalfAMinute() {
        val vlc = Session("vlc", "org.videolan.vlc", "movie.mkv", null, play = Play.PLAYING)
        set(vlc)
        run(20_000)
        set(vlc.copy(play = Play.PAUSED))
        run(60_000)
        set(vlc)
        run(9_000)
        assertTrue(take().isEmpty())
        run(2_000)
        assertEquals(listOf(Action.Ask("org.videolan.vlc")), take())
        rules = Rules(asked = setOf("org.videolan.vlc"))
        run(300_000)
        assertTrue(take().isEmpty())
        rules = Rules(modes = mapOf("org.videolan.vlc" to AppMode.VIDEO))
        run(3_000)
        val np = take().single() as Action.NowPlaying
        assertEquals("VIDEO", np.track.videoSource)
        assertEquals("VIDEO", np.track.artist)
    }

    @Test fun browserFollowsTheSite() {
        rules = Rules(modes = mapOf(CHROME to AppMode.BROWSER))
        fun tab(domain: String?, artist: String? = "Автор") =
            Session("tab", CHROME, "Название", artist, play = Play.PLAYING, domain = domain)
        assertEquals("YOUTUBE", Tracker.resolve(tab("m.youtube.com"), rules)?.videoSource)
        assertNull(Tracker.resolve(tab("music.youtube.com"), rules)!!.videoSource)
        assertNull(Tracker.resolve(tab("example.com"), rules))
        assertNull(Tracker.resolve(tab("notyoutube.com"), rules))
        assertNull(Tracker.resolve(tab(null), rules))
        assertNull(Tracker.resolve(tab("youtube.com", artist = null), rules))
    }

    @Test fun youtubeIsNeverMusicWhateverWasSaved() {
        rules = Rules(modes = mapOf(YT to AppMode.MUSIC))
        assertEquals("YOUTUBE", Tracker.resolve(video(), rules)?.videoSource)
    }

    @Test fun aBrowserIsNeverSentAsOneKind() {
        val opera = "com.opera.mini.native"
        rules = Rules(modes = mapOf(opera to AppMode.MUSIC), browsers = Apps.browsers + opera)
        assertNull(rules.mode(opera))
        assertNull(Tracker.resolve(song(pkg = opera), rules))
        assertEquals(listOf(AppMode.BROWSER, AppMode.OFF), Apps.choices(opera, rules.browsers))
    }

    @Test fun firefoxIsNotOffered() = assertEquals(AppMode.OFF, rules.mode("org.mozilla.firefox"))

    @Test fun theSiteAddressIsNotAnAuthor() {
        rules = Rules(modes = mapOf(CHROME to AppMode.BROWSER))
        val tab = Session("tab", CHROME, "Название", "youtube.com", play = Play.PLAYING, domain = "youtube.com")
        assertEquals("YOUTUBE", Tracker.resolve(tab, rules)?.artist)
        assertNull(Tracker.resolve(tab.copy(artist = "soundcloud.com", domain = "soundcloud.com"), rules))
    }

    @Test fun coversComeOnlyFromPublicHosts() {
        assertEquals("https://i.scdn.co/image/1", Apps.publicCover("https://i.scdn.co/image/1"))
        assertNull(Apps.publicCover("https://music.home.example/rest/getCoverArt?u=me&p=secret"))
        assertNull(Apps.publicCover("http://i.scdn.co/image/1"))
        assertNull(Apps.publicCover("https://i.scdn.co.evil.com/1"))
        assertNull(Apps.publicCover("https://i.scdn.co@evil.com/1"))
        assertEquals(
            "https://i1.sndcdn.com/artworks-abc-t500x500.jpg",
            Apps.publicCover("content://com.soundcloud.android.imageProvider/artworks-abc-t500x500.jpg?_HOST_=i1.sndcdn.com&_PROTOCOL_=https"),
        )
        assertNull(Apps.publicCover("content://com.example/cover.jpg?_HOST_=evil.com"))
        assertNull(Apps.publicCover("content://media/external/audio/albumart/12"))
    }

    @Test fun adsCastAndPodcastsAreSkipped() {
        assertNull(Tracker.resolve(song().copy(ad = true), rules))
        assertNull(Tracker.resolve(video().copy(remote = true), rules))
        assertNull(Tracker.resolve(song().copy(mediaId = "spotify:episode:1"), rules))
        assertNull(Tracker.resolve(song().copy(artist = " "), rules))
        assertNull(Tracker.resolve(video(title = " "), rules))
    }

    @Test fun fieldsAreCleaned() {
        val t = Tracker.resolve(
            song().copy(title = "  a \n b ", artist = "Кино - Topic", album = "", cover = "content://x", durationMs = -1), rules,
        )!!
        assertEquals("a b", t.title)
        assertEquals("Кино", t.artist)
        assertNull(t.album)
        assertNull(t.cover)
        assertNull(t.durationMs)
        assertEquals(256, Tracker.resolve(song("я".repeat(400)), rules)!!.title.length)
    }

    @Test fun aDetourNeitherRepeatsNorLosesAListen() {
        val long = video(duration = 3_600_000).copy(positionMs = null)
        set(long)
        run(300_000)
        set(song())
        run(10_000)
        set(long)
        run(600_000)
        assertEquals(1, take().count { it is Action.Listen })

        val other = video("Другой", duration = 3_600_000)
        set(other)
        run(230_000)
        set(song())
        run(5_000)
        set(other.copy(positionMs = 230_000))
        run(12_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun aVideoPausedForAnHourIsNotCountedAgain() {
        set(video(duration = 3_600_000))
        run(300_000)
        set(sessions[0].copy(play = Play.PAUSED))
        run(3_600_000)
        set(sessions[0].copy(play = Play.PLAYING))
        run(600_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun anAdJumpingToZeroDoesNotRepeatTheVideo() {
        set(video(duration = 3_600_000))
        run(400_000)
        set(sessions[0].copy(positionMs = 0))
        run(15_000)
        set(sessions[0].copy(positionMs = 400_000))
        run(600_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun aStalledPlayerYieldsToARealOne() {
        set(song())
        run(5_000)
        take()
        set(sessions[0], video(play = Play.BUFFERING))
        run(20_000)
        assertTrue(take().isEmpty())
        assertEquals(SPOTIFY, tracker.nowPlaying?.pkg)
    }

    @Test fun aHiccupDoesNotSwitchPlayers() {
        set(song())
        run(5_000)
        set(sessions[0], video())
        run(5_000)
        take()
        set(sessions[0], sessions[1].copy(play = Play.BUFFERING))
        run(3_000)
        set(sessions[0], sessions[1].copy(play = Play.PLAYING))
        run(5_000)
        assertTrue(take().isEmpty())
    }

    @Test fun seekThroughBufferingResendsPosition() {
        set(song())
        run(150_000)
        take()
        set(song(pos = 10_000, play = Play.BUFFERING))
        run(1_000)
        set(song(pos = 10_000))
        assertEquals(10_000L, (take().single() as Action.NowPlaying).positionMs)
    }

    @Test fun listenIsReportedEvenIfTheTimerWasLate() {
        set(video(duration = 200_000))
        run(3_000)
        now += 110_000
        set(video("Следующий"))
        assertEquals("Обзор: новый телефон", take().filterIsInstance<Action.Listen>().single().track.title)
    }

    @Test fun titleArrivingBeforePositionDoesNotShiftTheStart() {
        rules = Rules(musicHistory = true)
        set(song(pos = 190_000))
        now += 500
        set(song(pos = 0))
        run(110_000)
        assertTrue(take().filterIsInstance<Action.Listen>().single().playedAtSec in 1_000L..1_001L)
    }

    @Test fun aCountedVideoIsRememberedAfterTheProcessDied() {
        set(video(duration = 3_600_000))
        run(300_000)
        assertEquals(1, take().count { it is Action.Listen })
        tracker = Tracker(tracker.counted)
        run(600_000)
        assertTrue(take().none { it is Action.Listen })
    }

    @Test fun aLiveStreamGrowingLongerIsNotResent() {
        set(video(duration = 1_000_000))
        run(3_000)
        repeat(20) {
            set(video(duration = 1_000_000L + it * 1_000))
            run(1_000)
        }
        assertEquals(1, take().count { it is Action.NowPlaying })
    }

    @Test fun aShortSongOnRepeatIsCounted() {
        rules = Rules(musicHistory = true)
        val jingle = song().copy(durationMs = 40_000)
        repeat(3) {
            set(jingle)
            run(39_900)
        }
        assertEquals(3, take().count { it is Action.Listen })
    }

    @Test fun fastPlaybackCountsWhatWasWatched() {
        set(video(duration = 200_000).copy(speed = 2.5f))
        run(45_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun aFrozenPausedPlayerAddsNothing() {
        set(video(duration = 3_600_000))
        run(60_000)
        val pausedAt = now + 1_000
        now += 3_600_000
        set(sessions[0].copy(play = Play.PAUSED, changedAt = pausedAt))
        run(10_000)
        set(sessions[0].copy(play = Play.PLAYING))
        run(170_000)
        assertTrue(take().none { it is Action.Listen })
        run(20_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun aFrozenProcessDoesNotCountTheWholeGap() {
        set(video(duration = 7_200_000))
        run(3_000)
        now += 10 * 3_600_000
        step()
        val listen = take().filterIsInstance<Action.Listen>()
        assertEquals(1, listen.size)
    }

    @Test fun liveMusicGrowingDurationNotResent() {
        set(song()); run(3_000)
        repeat(20) { i -> set(sessions[0].copy(durationMs = 300_000L + i * 1000)); run(1_000) }
        assertEquals(1, take().count { it is Action.NowPlaying })
    }

    @Test fun hugePositionBackdates() {
        rules = Rules(musicHistory = true)
        now = 100_000_000L
        val t0 = now / 1000
        set(song(pos = 50_000_000).copy(durationMs = null)); run(250_000)
        assertEquals(t0, take().filterIsInstance<Action.Listen>().single().playedAtSec)
    }

    @Test fun detoursKeepTheMainVideo() {
        val v = video("Main", duration = 3_600_000)
        set(v); run(15_000)
        repeat(10) { i -> set(song("s$i")); run(5_000); set(v.copy(positionMs = 15_000L * (i + 1))); run(15_000) }
        run(90_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun oldStatusClearedWhileOtherPlayerBuffersForever() {
        set(video()); run(5_000)
        set(video(play = Play.PAUSED), song(play = Play.BUFFERING)); run(60_000)
        assertEquals(1, take().count { it is Action.Clear })
    }

    @Test fun bufferThenPauseThenOther() {
        rules = Rules(musicHistory = true)
        set(song()); run(5_000)
        set(song(pos = 5_000, play = Play.BUFFERING)); run(2_000)
        set(song(pos = 5_000, play = Play.PAUSED)); run(1_000)
        set(song(pos = 5_000, play = Play.BUFFERING)); run(1_000)
        set(song(pos = 5_000)); run(100_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun freezeOverTrackChangeWithSeek() {
        rules = Rules(musicHistory = true)
        set(song("A")); run(3_000)
        now += 10_000
        val b = song("B", pos = 0); now += 150_000
        set(b.copy(positionMs = 100_000, changedAt = now - 1_000))
        assertTrue(take().none { it is Action.Listen })
    }

    /** Like run, but no extra look at the end: the next event comes from the player. */
    private fun quiet(ms: Long) {
        val end = now + ms
        while (true) {
            val wake = step()
            if (wake == null || now + wake >= end) break
            now += wake; advance(wake)
        }
        advance(end - now); now = end
    }

    @Test fun rewatchAfterTheEndIsCounted() {
        set(video(duration = 600_000)); quiet(600_000)
        set(sessions[0].copy(play = Play.PAUSED)); run(60_000)
        set(video(duration = 600_000)); run(300_000)
        assertEquals(2, take().count { it is Action.Listen })
    }

    @Test fun skippedSongReturnedLaterHasOwnStart() {
        rules = Rules(musicHistory = true)
        set(song()); quiet(40_000)
        set(song("B")); quiet(200_000)
        val again = now / 1000
        set(song()); run(110_000)
        assertEquals(again, take().filterIsInstance<Action.Listen>().last().playedAtSec)
    }

    @Test fun shortSongAfterDetourCounted() {
        rules = Rules(musicHistory = true)
        val a = song().copy(durationMs = 40_000)
        set(a); quiet(40_000); set(song("B")); quiet(200_000); set(a); quiet(40_000); set(song("C")); run(1_000)
        assertEquals(3, take().count { it is Action.Listen })
    }

    @Test fun fiveDetoursControl() {
        val v = video("Main", duration = 3_600_000)
        set(v); run(15_000)
        repeat(5) { i -> set(song("s$i")); run(5_000); set(v.copy(positionMs = 15_000L * (i + 1))); run(15_000) }
        run(160_000)
        assertEquals(1, take().count { it is Action.Listen })
    }

    @Test fun normalAlbumLoop() {
        rules = Rules(musicHistory = true)
        repeat(3) { set(song("A")); quiet(200_000); set(song("B")); quiet(200_000) }
        set(); run(5_000)
        assertEquals(6, take().count { it is Action.Listen })
    }

    @Test fun theScreenKnowsWhyNothingIsSent() {
        val vlc = Session("vlc", "org.videolan.vlc", "movie", null, play = Play.PLAYING)
        rules = Rules(modes = mapOf(CHROME to AppMode.BROWSER, SPOTIFY to AppMode.OFF))
        fun why(s: Session) = Tracker.silent(listOf(s), rules)?.why
        assertEquals(Silent.Why.NOT_CHOSEN, why(vlc))
        assertEquals(Silent.Why.OFF, why(song()))
        assertEquals(Silent.Why.SITE, why(Session("c", CHROME, "x", "y", play = Play.PLAYING, domain = "example.com")))
        assertEquals(Silent.Why.CAST, why(video().copy(remote = true)))
        assertNull(why(video()))
        assertNull(why(vlc.copy(play = Play.PAUSED)))
    }

    @Test fun musicIsKeptForLastfmOnlyFromChosenApps() {
        rules = Rules(lastfm = true, noLastfm = setOf(SPOTIFY))
        set(song())
        run(150_000)
        assertTrue(take().none { it is Action.Listen })
        set(song("Звезда", pkg = YTM))
        run(150_000)
        assertEquals("Звезда", take().filterIsInstance<Action.Listen>().single().track.title)
    }

    @Test fun theSourceIsTheSiteInABrowser() {
        assertEquals("music.youtube.com", Apps.source(CHROME, "https://music.youtube.com", Apps.browsers))
        assertEquals("youtube.com", Apps.source(CHROME, "m.youtube.com", Apps.browsers))
        assertEquals(CHROME, Apps.source(CHROME, "example.com", Apps.browsers))
        assertEquals(CHROME, Apps.source(CHROME, null, Apps.browsers))
        assertEquals(YTM, Apps.source(YTM, "youtube.com", Apps.browsers))
    }
}
