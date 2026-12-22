package cc.spoteez.presence

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GamesTest {
    private val brawl = Game("com.supercell.brawlstars", "Brawl Stars", 100)

    @Test fun theLastResumedAndNotStoppedAppIsInFront() {
        val f = Foreground()
        f.resumed("launcher", "Home", 1)
        f.resumed("game", "Play", 2)
        f.stopped("launcher", "Home")
        assertEquals("game" to 2L, f.top())
        f.resumed("gms", "SignIn", 3)
        assertEquals("gms", f.top()?.first)
        f.stopped("gms", "SignIn")
        assertEquals("game" to 2L, f.top())
        // The next screen of the same game, then the old one goes away.
        f.resumed("game", "Shop", 4)
        f.stopped("game", "Play")
        assertEquals("game" to 4L, f.top())
        f.clear()
        assertNull(f.top())
    }

    @Test fun heartbeatsOnChangeThenEveryHalfMinute() = runBlocking {
        val sent = ArrayList<String>()
        var code = 200
        var now = 0L
        val reporter = GameReporter({ _, path, _, body -> sent += "$path $body"; Reply(code) }, Dispatchers.Unconfined) { now }
        reporter.tell("spd_a", null)
        assertEquals(0, sent.size)
        reporter.tell("spd_a", brawl)
        assertEquals("""/heartbeat {"game":{"package":"com.supercell.brawlstars","name":"Brawl Stars"},"started_at":100}""", sent.single())
        now = 10_000
        reporter.tell("spd_a", brawl)
        assertEquals(1, sent.size)
        now = 30_000
        reporter.tell("spd_a", brawl)
        assertEquals(2, sent.size)
        code = 0
        reporter.tell("spd_a", null)
        code = 200
        reporter.tell("spd_a", null)
        reporter.tell("spd_a", null)
        assertEquals(listOf("/heartbeat {}", "/heartbeat {}"), sent.drop(2))
    }
}
