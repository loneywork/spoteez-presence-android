package cc.spoteez.presence

import kotlinx.serialization.Serializable

@Serializable
enum class AppMode { MUSIC, VIDEO, BROWSER, OFF }

/** Apps we know, and the video sources the server accepts. */
object Apps {
    private val youtube = setOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.rvx.android.youtube",
        "app.morphe.android.youtube",
        "anddea.youtube",
        "com.vanced.android.youtube",
        "org.schabi.newpipe",
        "com.github.libretube",
    )

    private val music = setOf(
        "com.google.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "app.rvx.android.apps.youtube.music",
        "app.morphe.android.apps.youtube.music",
        "com.vanced.android.apps.youtube.music",
        "anddea.youtube.music",
        "com.spotify.music",
        "ru.yandex.music",
        "com.uma.musicvk",
        "com.soundcloud.android",
        "com.zvooq.openplay",
        "ru.mts.music.android",
        "com.apple.android.music",
        "com.aspiro.tidal",
        "deezer.android.app",
        "com.maxmpz.audioplayer",
        "com.sec.android.app.music",
        "com.bandcamp.android",
    )

    private val videoSources = youtube.associateWith { "YOUTUBE" } + mapOf(
        "com.vk.vkvideo" to "VK VIDEO",
        "ru.rutube.app" to "RUTUBE",
        "tv.twitch.android.app" to "TWITCH",
        "com.vimeo.android.videoapp" to "VIMEO",
        "com.kinopub" to "KINOPUB",
        "pub.tushflix" to "KINOPUB",
        "pub.moskwin.tv" to "KINOPUB",
        "ru.kinopoisk" to "VIDEO",
        "ru.ivi.client" to "VIDEO",
        "ru.more.play" to "VIDEO",
        "com.netflix.mediaclient" to "VIDEO",
        "com.mxtech.videoplayer.ad" to "VIDEO",
        "com.brouken.player" to "VIDEO",
        "is.xyz.mpv" to "VIDEO",
    )

    val browsers = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.yandex.browser",
        "com.brave.browser",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
        "com.opera.browser",
        "com.vivaldi.browser",
        "org.mozilla.firefox",
    )

    private val silent = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.instagram.android")

    val known: Set<String> = music + videoSources.keys + browsers

    /** null means "ask the user". Browsers are asked about as well. */
    fun defaultMode(pkg: String): AppMode? = when (pkg) {
        in music -> AppMode.MUSIC
        in videoSources -> AppMode.VIDEO
        in silent -> AppMode.OFF
        else -> null
    }

    fun videoSource(pkg: String): String = videoSources[pkg] ?: "VIDEO"

    private val musicSites = listOf(
        "music.youtube.com", "music.yandex.ru", "music.yandex.com", "music.yandex.by", "music.yandex.kz",
        "open.spotify.com", "soundcloud.com", "deezer.com", "music.apple.com", "tidal.com", "bandcamp.com", "zvuk.com",
    )

    private val videoSites = listOf(
        "youtube.com" to "YOUTUBE", "youtu.be" to "YOUTUBE", "kino.pub" to "KINOPUB", "rutube.ru" to "RUTUBE",
        "twitch.tv" to "TWITCH", "vimeo.com" to "VIMEO", "vkvideo.ru" to "VK VIDEO",
    )

    sealed interface Site {
        data object Music : Site
        data class Video(val source: String) : Site
    }

    /** Which kind of player the browser tab is; null for sites we do not know, and those are never sent. */
    fun site(domain: String?): Site? {
        val host = domain?.trim()?.lowercase()
            ?.removePrefix("https://")?.removePrefix("http://")
            ?.substringBefore('/')?.substringBefore(':') ?: return null
        fun on(name: String) = host == name || host.endsWith(".$name")
        if (musicSites.any(::on)) return Site.Music
        return videoSites.firstOrNull { on(it.first) }?.let { Site.Video(it.second) }
    }
}
