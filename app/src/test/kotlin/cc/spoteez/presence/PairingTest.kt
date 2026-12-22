package cc.spoteez.presence

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.nullable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PairingTest {
    private val calls = ArrayList<Pair<String, String?>>()
    private val tokens = ArrayList<String>()
    private val names = ArrayList<String?>()
    private var poll = Reply(202, """{"status":"pending"}""")
    private var pair = Reply(200, """{"code":"ABCDEFGH","secret":"s","url":"https://t.me/x","expires_in":600,"interval":2}""")

    private val file = File.createTempFile("pair", "")
    private fun saved() = Saved(file, PendingPair.serializer().nullable, null)
    private lateinit var pending: Saved<PendingPair?>

    private fun TestScope.pairing(store: Saved<PendingPair?> = saved()) = Pairing(
        { _, path, token, body ->
            assertEquals(null, token)
            calls += path to body
            if (path == "/pair") pair else poll
        },
        backgroundScope, StandardTestDispatcher(testScheduler), { testScheduler.currentTime / 1000 }, store.also { pending = it },
    ) { token, user -> tokens += token; user?.let { names += it.firstName } }

    @Test fun confirmedInTelegram() = runTest {
        val p = pairing()
        p.start("  Galaxy S25 Ultra ", "0.2.0")
        advanceTimeBy(5_000)
        assertEquals("""{"device_name":"Galaxy S25 Ultra","os":"android","app_version":"0.2.0"}""", calls[0].second)
        assertEquals(PairState.Waiting("ABCDEFGH", "https://t.me/x"), p.state.value)
        poll = Reply(200, """{"status":"approved","token":"spd_1","user":{"id":7,"first_name":"Вася","username":"v"}}""")
        advanceTimeBy(3_000)
        assertEquals(listOf("spd_1"), tokens)
        assertEquals(listOf<String?>("Вася"), names)
        assertEquals(null, pending.value)
        assertEquals(PairState.Idle, p.state.value)
    }

    @Test fun lostConnectionIsNotTheEnd() = runTest {
        val p = pairing()
        p.start("x", "1")
        poll = Reply(0)
        advanceTimeBy(20_000)
        assertTrue((p.state.value as PairState.Waiting).offline)
        poll = Reply(502, "<html>")
        advanceTimeBy(20_000)
        poll = Reply(200, """{"token":"spd_1"}""")
        advanceTimeBy(3_000)
        assertEquals(listOf("spd_1"), tokens)
    }

    @Test fun failuresAreToldApart() = runTest {
        val p = pairing()
        fun failure() = (p.state.value as PairState.Failed).why
        for ((reply, why) in listOf(
            Reply(0) to PairState.Why.NETWORK, Reply(429, "{}") to PairState.Why.TOO_OFTEN,
            Reply(400, """{"error":"bad_os"}""") to PairState.Why.NOT_READY, Reply(503, "") to PairState.Why.SERVER,
        )) {
            pair = reply
            p.start("x", "1")
            runCurrent()
            assertEquals(why, failure())
        }
        pair = Reply(200, """{"code":"A","secret":"s","url":"u"}""")
        for ((code, why) in listOf(403 to PairState.Why.REJECTED, 410 to PairState.Why.EXPIRED)) {
            poll = Reply(code, "{}")
            p.start("x", "1")
            advanceTimeBy(3_000)
            assertEquals(why, failure())
        }
    }

    @Test fun theCodeRunsOutAndCancelStopsPolling() = runTest {
        val p = pairing()
        p.start("x", "1")
        advanceTimeBy(610_000)
        assertEquals(PairState.Failed(PairState.Why.EXPIRED), p.state.value)
        p.start("x", "1")
        advanceTimeBy(5_000)
        p.cancel()
        val before = calls.size
        advanceTimeBy(60_000)
        assertEquals(before, calls.size)
        assertEquals(PairState.Idle, p.state.value)
    }

    @Test fun theProcessDiedWhileTelegramWasOpen() = runTest {
        val first = pairing()
        first.start("x", "1")
        advanceTimeBy(3_000)
        poll = Reply(200, """{"token":"spd_1"}""")
        // Another process reads the same file and picks up where the first one stopped.
        val second = pairing(saved())
        second.resume()
        runCurrent()
        assertEquals("spd_1", tokens.first())
        assertEquals(1, calls.count { it.first == "/pair" })
    }

    @Test fun anOldCodeIsCheckedOnceAndForgotten() = runTest {
        saved().update { PendingPair("A", "s", "u", untilSec = -1, interval = 2) }
        val p = pairing()
        p.resume()
        runCurrent()
        assertEquals(listOf("/pair/poll"), calls.map { it.first })
        assertEquals(PairState.Failed(PairState.Why.EXPIRED), p.state.value)
        assertEquals(null, pending.value)
    }
}
