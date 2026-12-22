package cc.spoteez.presence

import kotlinx.serialization.Serializable

@Serializable
enum class AppMode { MUSIC, VIDEO, BROWSER, OFF }

/** Apps we know, and the video sources the server accepts. */
object Apps {
    val youtube = setOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.rvx.android.youtube",
        "app.morphe.android.youtube",
        "anddea.youtube",
        "com.vanced.android.youtube",
        "org.schabi.newpipe",
        "com.github.libretube",
        "com.google.android.apps.youtube.kids",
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
        "ru.start.androidmobile" to "VIDEO",
        "ru.rt.video.app.mobile" to "VIDEO",
        "gpm.tnt_premier" to "VIDEO",
        "ru.mts.mtstv" to "VIDEO",
        "com.vgtrk.smotrim" to "VIDEO",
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
    )

    /** Firefox does not tell which site is playing, so there is nothing safe to send. */
    val unsupported = setOf(
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
    )

    private val silent = setOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.instagram.android")

    /** Spotify scrobbles to Last.fm on its own when linked there. */
    val scrobblesItself = setOf("com.spotify.music", "open.spotify.com")

    val known: Set<String> = music + videoSources.keys + browsers

    /** null means "ask the user". Browsers are asked about as well. */
    fun defaultMode(pkg: String): AppMode? = when (pkg) {
        in music -> AppMode.MUSIC
        in videoSources -> AppMode.VIDEO
        in silent, in unsupported -> AppMode.OFF
        else -> null
    }

    /** YouTube is always video and a browser is always judged by the site, whatever was saved before. */
    fun choices(pkg: String, browsers: Set<String>): List<AppMode> = when (pkg) {
        in unsupported -> listOf(AppMode.OFF)
        in youtube -> listOf(AppMode.VIDEO, AppMode.OFF)
        in browsers -> listOf(AppMode.BROWSER, AppMode.OFF)
        else -> listOf(AppMode.MUSIC, AppMode.VIDEO, AppMode.OFF)
    }

    private val coverHosts = listOf(
        "dzcdn.net", "sndcdn.com", "scdn.co", "spotifycdn.com", "avatars.yandex.net", "mzstatic.com",
        "googleusercontent.com", "ytimg.com", "resources.tidal.com", "userapi.com", "bcbits.com",
    )

    /** Covers only from public music CDNs: a home server's link may carry the person's login. */
    fun publicCover(link: String?): String? {
        val url = link?.let(::unwrap)
        if (url == null || url.length > 1024 || !url.startsWith("https://")) return null
        val host = url.removePrefix("https://").takeWhile { it != '/' && it != '?' && it != '#' }.lowercase()
        return url.takeIf { coverHosts.any { host == it || host.endsWith(".$it") } }
    }

    /** SoundCloud hands out its covers as content://…/path.jpg?_HOST_=i1.sndcdn.com. */
    private fun unwrap(link: String): String {
        if (!link.startsWith("content://")) return link
        val host = Regex("[?&]_HOST_=([A-Za-z0-9.-]+)").find(link)?.groupValues?.get(1) ?: return link
        return "https://$host/" + link.removePrefix("content://").substringBefore('?').substringAfter('/', "")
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

    /** What the server counts listens by: the app, or the site for a browser. */
    fun source(pkg: String, domain: String?, browsers: Set<String>): String {
        if (pkg !in browsers) return pkg
        val host = host(domain) ?: return pkg
        return (musicSites + videoSites.map { it.first }).filter { host == it || host.endsWith(".$it") }.maxByOrNull { it.length } ?: pkg
    }

    private fun host(domain: String?): String? = domain?.trim()?.lowercase()
        ?.removePrefix("https://")?.removePrefix("http://")?.substringBefore('/')?.substringBefore(':')

    /** Which kind of player the browser tab is; null for sites we do not know, and those are never sent. */
    fun site(domain: String?): Site? {
        val host = host(domain) ?: return null
        fun on(name: String) = host == name || host.endsWith(".$name")
        if (musicSites.any(::on)) return Site.Music
        return videoSites.firstOrNull { on(it.first) }?.let { Site.Video(it.second) }
    }
}
