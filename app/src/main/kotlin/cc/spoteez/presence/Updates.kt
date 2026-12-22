package cc.spoteez.presence

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class Update(val version: String, val url: String)

@Serializable
data class Release(@SerialName("tag_name") val tag: String, val assets: List<Asset> = emptyList()) {
    @Serializable
    data class Asset(val name: String, @SerialName("browser_download_url") val url: String)
}

/** New versions come from the releases on GitHub; the system installs one only if our key has signed it. */
object Updates {
    const val DOWNLOADS = "https://github.com/loneywork/spoteez-presence-android/releases/download/"
    const val EVERY_MS = 24 * 3_600_000L
    /** Opening the app looks again sooner than the daily round. */
    const val ON_OPEN_MS = 3_600_000L

    /** Compares dotted numbers; anything else is never newer. */
    fun newer(version: String, than: String): Boolean {
        fun parts(v: String): List<Int>? {
            val numbers = v.removePrefix("v").split('.').map { it.toIntOrNull() }
            return numbers.filterNotNull().takeIf { it.size == numbers.size }
        }
        val a = parts(version) ?: return false
        val b = parts(than) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff > 0
        }
        return false
    }

    /** What the latest release offers over [current]; only a file from our own releases is ever suggested. */
    fun found(release: Release, current: String, downloads: String = DOWNLOADS): Update? {
        if (!newer(release.tag, current)) return null
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk") && it.url.startsWith(downloads) } ?: return null
        return Update(release.tag.removePrefix("v"), apk.url)
    }
}
