package cc.spoteez.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
    private val apk = Release.Asset("SpoTEEZ-Presence-0.6.0.apk", Updates.DOWNLOADS + "v0.6.0/SpoTEEZ-Presence-0.6.0.apk")

    @Test fun versionsAreComparedAsNumbers() {
        assertTrue(Updates.newer("v0.10.0", "0.9.3"))
        assertTrue(Updates.newer("1.0", "0.9.9"))
        assertFalse(Updates.newer("v0.5.0", "0.5"))
        assertFalse(Updates.newer("0.4.9", "0.5.0"))
        assertFalse(Updates.newer("nightly", "0.5.0"))
    }

    @Test fun onlyANewerApkFromOurReleasesIsOffered() {
        val release = json.decodeFromString<Release>(
            """{"tag_name":"v0.6.0","draft":false,"assets":[{"name":"${apk.name}","browser_download_url":"${apk.url}","size":1}]}""",
        )
        assertEquals(Update("0.6.0", apk.url), Updates.found(release, "0.5.0"))
        assertNull(Updates.found(release, "0.6.0"))
        assertNull(Updates.found(Release("v0.6.0"), "0.5.0"))
        assertNull(Updates.found(Release("v0.6.0", listOf(apk.copy(url = "https://example.com/a.apk"))), "0.5.0"))
    }
}
