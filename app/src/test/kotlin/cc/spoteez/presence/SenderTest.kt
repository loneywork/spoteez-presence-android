package cc.spoteez.presence

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SenderTest {
    private data class Call(val method: String, val path: String, val body: String?)

    private val calls = ArrayList<Call>()
    private var answer: (Call) -> Reply = { Reply(200, "{}") }
    private val video = Track("yt", "Канал", "Ролик", videoSource = "YOUTUBE", durationMs = 7_200_000)
    private val song = Track("sp", "Кино", "Кукушка", durationMs = 200_000)
    private var rules = Rules(modes = mapOf("yt" to AppMode.VIDEO, "sp" to AppMode.MUSIC), musicHistory = true)
    private var token: String? = "stu_x"
    private var learned: PhoneLastfm? = null
    private var awake = false
    private lateinit var delivered: Saved<List<Delivered>>
    private lateinit var queue: Saved<List<QueuedListen>>
    private val dir = File.createTempFile("spoteez", "").let { it.delete(); it.mkdirs(); it }

    private fun TestScope.sender(token: String? = "stu_x"): Sender {
        this@SenderTest.token = token
        delivered = Saved(File(dir, "d"), ListSerializer(Delivered.serializer()), emptyList())
        queue = Saved(File(dir, "q"), ListSerializer(QueuedListen.serializer()), emptyList())
        val http = Http { method, path, _, body -> Call(method, path, body).also { calls += it }.let(answer) }
        return Sender(
            { this@SenderTest.token }, { rules }, queue, delivered, http, backgroundScope, StandardTestDispatcher(testScheduler),
            clock = { testScheduler.currentTime }, wallSec = { 10_000_000 + testScheduler.currentTime / 1000 },
            onLastfm = { learned = it },
            stayAwake = { awake = it > 0 },
        ).also { it.start() }
    }

    private fun listen(track: Track, at: Long = 10_000_000) = Action.Listen(track, at)

    @Test fun videoNeverGoesToTheMusicRoute() = runTest {
        val s = sender()
        s.post(Action.NowPlaying(video, 1000))
        s.post(listen(video))
        s.post(listen(song))
        runCurrent()
        assertEquals(listOf("/video/now-playing", "/video/listens", "/listens"), calls.map { it.path })
        assertTrue(calls[0].body!!.contains("\"video_source\":\"YOUTUBE\""))
        assertFalse(calls[0].body!!.contains("duration_sec"))
        assertFalse(calls[2].body!!.contains("video_source"))
        assertFalse(calls.any { it.body!!.contains("lastfm") })
        assertTrue(queue.value.isEmpty())
    }

    @Test fun offlineKeepsTheQueueAndOnlyTheLastStatus() = runTest {
        answer = { Reply(0) }
        val s = sender()
        s.post(Action.NowPlaying(video, 0))
        s.post(listen(video))
        runCurrent()
        assertEquals(setOf(Problem.OFFLINE), s.problem.value)
        s.post(Action.NowPlaying(song, 10_000))
        advanceTimeBy(1_000)
        calls.clear()
        answer = { Reply(200, "{}") }
        advanceTimeBy(700_000)
        assertEquals(listOf("/now-playing", "/video/listens"), calls.map { it.path })
        assertTrue(s.problem.value.isEmpty())
    }

    @Test fun latePositionIsCorrected() {
        val body = Sender.nowPlaying(Action.NowPlaying(song, 10_000), late = 30_000)
        assertEquals(40, body.positionSec)
        assertEquals(200, Sender.nowPlaying(Action.NowPlaying(song, 10_000), late = 900_000).positionSec)
    }

    @Test fun badTokenStopsRetriesAndKeepsTheQueue() = runTest {
        answer = { Reply(401, """{"error":"unauthorized"}""") }
        val s = sender()
        s.post(listen(video))
        advanceTimeBy(3_600_000)
        assertEquals(1, calls.size)
        assertEquals(1, queue.value.size)
        assertTrue(Problem.BAD_TOKEN in s.problem.value)
        answer = { Reply(200, "{}") }
        s.retry()
        runCurrent()
        assertTrue(queue.value.isEmpty())
        assertTrue(s.problem.value.isEmpty())
    }

    @Test fun lastfmTroubleDoesNotHoldVideos() = runTest {
        answer = { if (it.path == "/listens") Reply(409, """{"error":"lastfm_auth_required"}""") else Reply(200, "{}") }
        val s = sender()
        s.post(listen(song))
        s.post(listen(video))
        runCurrent()
        assertEquals(listOf(false), queue.value.map { it.video })
        assertTrue(Problem.LASTFM in s.problem.value)
    }

    @Test fun rejectedBatchIsDropped() = runTest {
        answer = { Reply(400, """{"error":"bad_listens"}""") }
        val s = sender()
        s.post(listen(video))
        advanceTimeBy(60_000)
        assertTrue(queue.value.isEmpty())
        assertEquals(1, calls.size)
    }

    @Test fun queueGoesInBatchesAndDropsTheOld() = runTest {
        val s = sender()
        s.post(listen(video, at = 1))
        repeat(120) { s.post(listen(video.copy(title = "r$it"), at = 10_000_000L - it)) }
        runCurrent()
        assertEquals(3, calls.size)
        assertFalse(calls.any { it.body!!.contains("\"played_at\":1,") || it.body.contains("\"played_at\":1}") })
    }

    @Test fun pauseDoesNotEraseTheComputersStatus() = runTest {
        answer = { Reply(200, """{"now_playing":{"artist":"Другой","track":"Трек с ПК"}}""") }
        val s = sender()
        s.post(Action.Clear(video))
        runCurrent()
        assertEquals(listOf("GET"), calls.map { it.method })
        calls.clear()
        answer = { Reply(200, """{"now_playing":{"artist":"Канал","track":"Ролик"}}""") }
        s.post(Action.Clear(video))
        runCurrent()
        assertEquals(listOf("GET", "DELETE"), calls.map { it.method })
    }

    @Test fun theQueueFollowsTheCurrentSettings() = runTest {
        answer = { Reply(0) }
        val s = sender()
        s.post(listen(video))
        s.post(listen(song))
        runCurrent()
        answer = { Reply(200, "{}") }
        calls.clear()

        rules = rules.copy(paused = true)
        s.retry()
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(2, queue.value.size)

        rules = rules.copy(paused = false, modes = mapOf("yt" to AppMode.OFF, "sp" to AppMode.VIDEO))
        s.retry()
        runCurrent()
        assertTrue(calls.isEmpty())
        assertTrue(queue.value.isEmpty())
    }

    @Test fun unexpectedAnswersDoNotLoseTheQueue() = runTest {
        for (code in listOf(-1, 302, 403, 404, 408, 429, 502)) {
            answer = { Reply(code, "<html>") }
            val s = sender()
            s.post(listen(video))
            runCurrent()
            assertEquals("code $code", 1, queue.value.size)
            answer = { Reply(200, "{}") }
            advanceTimeBy(6_000)
            assertTrue("code $code", queue.value.isEmpty())
        }
    }

    @Test fun anOlderStatusIsTakenDownIfTheNewerNeverArrived() = runTest {
        val s = sender()
        s.post(Action.NowPlaying(video, 0))
        runCurrent()
        s.post(Action.Clear(song))
        calls.clear()
        answer = { Reply(200, """{"now_playing":{"artist":"Канал","track":"Ролик"}}""") }
        runCurrent()
        assertEquals(listOf("GET", "DELETE"), calls.map { it.method })
        assertTrue(delivered.value.isEmpty())
    }

    @Test fun statusLeftByAKilledProcessIsTakenDown() = runTest {
        val s = sender()
        delivered.update { listOf(Delivered("Канал", "Ролик", "YOUTUBE")) }
        answer = { Reply(200, """{"now_playing":{"artist":"Канал","track":"Ролик"}}""") }
        s.clearLeftover()
        runCurrent()
        assertEquals(listOf("GET", "DELETE"), calls.map { it.method })
    }

    @Test fun aLongQueueDoesNotHoldTheStatus() = runTest {
        val s = sender()
        repeat(200) { s.post(listen(video.copy(title = "r$it"), at = 10_000_000L - it)) }
        answer = {
            if (calls.size == 1) s.post(Action.NowPlaying(song, 0))
            Reply(200, "{}")
        }
        runCurrent()
        assertEquals("/now-playing", calls[1].path)
    }

    @Test fun nothingIsSentWithoutAToken() = runTest {
        val s = sender(token = null)
        s.post(Action.NowPlaying(video, 0))
        advanceTimeBy(60_000)
        assertTrue(calls.isEmpty())
    }

    @Test fun subscriptionIsReported() = runTest {
        answer = { Reply(200, """{"accepted":0,"pending":1,"subscription_required":true}""") }
        val s = sender()
        s.post(listen(video))
        runCurrent()
        assertTrue(Problem.SUBSCRIBE in s.problem.value)
        assertTrue(queue.value.isEmpty())
    }

    @Test fun settingsSurviveARestartAndABrokenFile() {
        val file = File(dir, "settings")
        val changed = Settings(token = "stu_x", modes = mapOf("a" to AppMode.VIDEO), asked = setOf("a"))
        Saved(file, Settings.serializer(), Settings()).update { changed }
        assertEquals(changed, Saved(file, Settings.serializer(), Settings()).value)
        file.writeText("{broken")
        assertEquals(Settings(), Saved(file, Settings.serializer(), Settings()).value)
    }

    @Test fun backoffGrowsToTenMinutes() {
        assertEquals(5_000L, Sender.backoff(1))
        assertEquals(10_000L, Sender.backoff(2))
        assertEquals(600_000L, Sender.backoff(50))
    }

    @Test fun nbspTitleIsTakenDown() = runTest {
        val s = sender()
        val t = Tracker.resolve(Session("a", "com.google.android.youtube", "Кино\u00A0Кукушка\u3000live", "Канал", play = Play.PLAYING), Rules())!!
        s.post(Action.NowPlaying(t, 0)); runCurrent()
        calls.clear()
        answer = { Reply(200, """{"now_playing":{"artist":"Канал","track":"Кино Кукушка live"}}""") }
        s.post(Action.Clear(t)); runCurrent()
        assertEquals(listOf("GET", "DELETE"), calls.map { it.method })
    }

    @Test fun lostReplyThenOtherTrackThenPause() = runTest {
        val s = sender()
        val b = song.copy(title = "B")
        answer = { Reply(0) }
        s.post(Action.NowPlaying(song, 0)); runCurrent()
        s.post(Action.NowPlaying(b, 0)); runCurrent()
        s.post(Action.Clear(b))
        calls.clear()
        answer = { Reply(200, """{"now_playing":{"artist":"Кино","track":"Кукушка"}}""") }
        runCurrent()
        assertEquals(listOf("GET", "DELETE"), calls.map { it.method })
    }

    @Test fun disconnectWhileFirstStatusInFlight() = runTest {
        val s = sender()
        answer = { c -> if (c.method == "POST") { token = null; s.disconnect("stu_x") }; Reply(200, """{"now_playing":{"artist":"Кино","track":"Кукушка"}}""") }
        s.post(Action.NowPlaying(song, 0)); runCurrent()
        assertTrue(calls.any { it.method == "DELETE" })
    }

    @Test fun statusAfterTokenReplaced() = runTest {
        val s = sender()
        answer = { Reply(401, "{}") }
        s.post(Action.NowPlaying(song, 0)); runCurrent()
        calls.clear(); answer = { Reply(200, "{}") }
        token = "stu_new"; s.retry(); runCurrent()
        assertEquals(listOf("/now-playing"), calls.map { it.path })
    }

    @Test fun anotherAccountHearsWhatIsPlayingAndTheOldOneForgets() = runTest {
        val s = sender()
        s.post(Action.NowPlaying(song, 0))
        runCurrent()
        calls.clear()
        answer = { Reply(200, """{"now_playing":{"artist":"Кино","track":"Кукушка"}}""") }
        token = "stu_other"
        s.reconnect("stu_x")
        runCurrent()
        assertEquals(setOf("GET", "DELETE", "POST"), calls.map { it.method }.toSet())
        assertEquals(listOf(Delivered("Кино", "Кукушка")), delivered.value)
    }

    @Test fun lastfmFollowsTheSwitchAndTheApp() = runTest {
        rules = Rules(modes = mapOf("sp" to AppMode.MUSIC, "ytm" to AppMode.MUSIC, "yt" to AppMode.VIDEO), lastfm = true, noLastfm = setOf("sp"))
        val other = Track("ytm", "Кино", "Звезда", durationMs = 200_000, source = "music.youtube.com")
        val s = sender()
        s.post(Action.NowPlaying(other, 0))
        s.post(listen(other))
        s.post(listen(song, at = 9_999_000))
        s.post(listen(video, at = 9_998_000))
        runCurrent()
        assertTrue(calls.single { it.path == "/now-playing" }.body!!.contains("\"app\":\"music.youtube.com\",\"lastfm\":true"))
        val music = calls.single { it.path == "/listens" }.body!!
        assertTrue(music.contains("Звезда") && music.contains("\"lastfm\":true"))
        assertFalse("not for history and not for Last.fm", music.contains("Кукушка"))
        assertFalse(calls.single { it.path == "/video/listens" }.body!!.contains("lastfm"))
    }

    @Test fun unlinkingAPhoneLeavesTheStatusToTheServer() = runTest {
        val s = sender(token = "spd_x")
        s.post(Action.NowPlaying(song, 0))
        runCurrent()
        calls.clear()
        s.disconnect("spd_x")
        runCurrent()
        assertTrue(calls.isEmpty())
        assertTrue(delivered.value.isEmpty())
    }

    @Test fun musicWaitsUntilTheLastfmSwitchIsKnown() = runTest {
        rules = Rules(modes = mapOf("sp" to AppMode.MUSIC, "yt" to AppMode.VIDEO), holdMusic = true)
        val s = sender()
        s.post(listen(song))
        s.post(listen(video, at = 9_999_000))
        runCurrent()
        assertEquals(listOf("/video/listens"), calls.map { it.path })
        assertEquals(1, queue.value.size)
        rules = rules.copy(holdMusic = false, lastfm = true)
        s.retry()
        runCurrent()
        assertTrue(calls.last().body!!.contains("\"lastfm\":true,\"only_lastfm\":true"))
        assertTrue(queue.value.isEmpty())
    }

    @Test fun decliningLastfmDropsWhatWaitedForIt() = runTest {
        rules = Rules(modes = mapOf("sp" to AppMode.MUSIC), holdMusic = true)
        val s = sender()
        s.post(listen(song))
        runCurrent()
        rules = rules.copy(holdMusic = false)
        s.retry()
        runCurrent()
        assertTrue(calls.isEmpty())
        assertTrue(queue.value.isEmpty())
    }

    @Test fun theSwitchIsLearnedFromAnyAnswer() = runTest {
        answer = { Reply(200, """{"ok":true,"lastfm":false,"phone_lastfm":{"connected":true,"enabled":true}}""") }
        val s = sender()
        s.post(Action.NowPlaying(video, 0))
        runCurrent()
        assertEquals(PhoneLastfm(connected = true, enabled = true), learned)
    }

    @Test fun reconnectingKeepsTheQueueUntilThePersonAnswers() {
        val before = Settings(token = "spd_1", lastfm = PhoneLastfm(true, true), modes = mapOf("sp" to AppMode.MUSIC))
        val waiting = QueuedListen(Sender.listen(listen(song)), "sp")
        assertTrue(waiting.allowed(before.rules(emptySet())))
        val reconnected = before.copy(token = "spd_2", lastfm = null, askLastfm = true)
        assertTrue(waiting.allowed(reconnected.rules(emptySet())))
        val known = reconnected.copy(lastfm = PhoneLastfm(true, false))
        assertTrue(waiting.allowed(known.rules(emptySet())))
        assertFalse(waiting.allowed(known.copy(askLastfm = false).rules(emptySet())))
        assertFalse("a pasted token has no switch", known.copy(token = "stu_1", askLastfm = false, lastfm = null).rules(emptySet()).holdMusic)
    }

    @Test fun spotifyInABrowserIsSpotifyToo() {
        val r = Rules(lastfm = true, noLastfm = Apps.scrobblesItself)
        assertFalse(r.toLastfm("com.android.chrome", "open.spotify.com"))
        assertTrue(r.toLastfm("com.android.chrome", "music.youtube.com"))
        assertFalse(r.keepsMusic("com.android.chrome", "open.spotify.com"))
    }

    @Test fun thePhoneStaysAwakeUntilTheStatusIsDelivered() = runTest {
        var during = false
        answer = { during = awake; Reply(200, "{}") }
        val s = sender()
        s.post(Action.NowPlaying(song, 0))
        runCurrent()
        assertTrue(during)
        assertFalse(awake)

        answer = { Reply(0) }
        s.post(Action.NowPlaying(video, 0))
        advanceTimeBy(8_000)
        assertTrue("the first retries are worth waiting for", awake)
        advanceTimeBy(120_000)
        assertFalse("but not a whole night without a connection", awake)
    }
}
