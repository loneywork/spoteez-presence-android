package cc.spoteez.presence

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@Serializable
data class NowPlayingBody(
    val artist: String,
    val track: String,
    val album: String? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("video_source") val videoSource: String? = null,
    @SerialName("duration_sec") val durationSec: Int? = null,
    @SerialName("position_sec") val positionSec: Int? = null,
    val app: String? = null,
    val lastfm: Boolean = false,
)

@Serializable
data class ListenBody(
    val artist: String,
    val track: String,
    @SerialName("played_at") val playedAt: Long,
    val album: String? = null,
    @SerialName("cover_url") val coverUrl: String? = null,
    @SerialName("video_source") val videoSource: String? = null,
    val app: String? = null,
    val lastfm: Boolean = false,
    @SerialName("only_lastfm") val onlyLastfm: Boolean = false,
)

@Serializable
data class PhoneLastfm(val connected: Boolean = false, val enabled: Boolean = false)

@Serializable
data class LastfmBody(val enabled: Boolean)

@Serializable
data class LastfmReply(val lastfm: PhoneLastfm)

@Serializable
data class ListensBody(val listens: List<ListenBody>)

@Serializable
data class GameBody(@SerialName("package") val pkg: String, val name: String)

/** A null game is left out, which tells the server that nothing is being played. */
@Serializable
data class HeartbeatBody(val game: GameBody? = null, @SerialName("started_at") val startedAt: Long? = null)

@Serializable
data class ServerTrack(val artist: String? = null, val track: String? = null)

@Serializable
data class Me(
    @SerialName("user_id") val userId: Long? = null,
    @SerialName("first_name") val firstName: String? = null,
    val username: String? = null,
    val lastfm: PhoneLastfm? = null,
    val subscribed: Boolean = true,
    @SerialName("now_playing") val nowPlaying: ServerTrack? = null,
)

@Serializable
data class ListensReply(@SerialName("subscription_required") val subscriptionRequired: Boolean = false)

/** Every answer to a phone tells whether Last.fm is on: it may have been switched in the bot. */
@Serializable
data class PhoneReply(@SerialName("phone_lastfm") val lastfm: PhoneLastfm? = null)

@Serializable
private data class ErrorReply(val error: String? = null)

/** [code] is 0 when the server could not be reached. */
data class Reply(val code: Int, val body: String = "") {
    val ok get() = code in 200..299
    val error: String? get() = runCatching { json.decodeFromString<ErrorReply>(body).error }.getOrNull()

    /** The server understood the request and will never accept it. */
    val rejected get() = code == 400 && error?.startsWith("bad_") == true

    /** Anything unexpected is worth sending again later, unchanged. */
    val temporary get() = !ok && !rejected && code != 401 && code != 409
}

fun interface Http {
    fun send(method: String, path: String, token: String?, body: String?): Reply
}

class UrlHttp(private val base: String) : Http {
    override fun send(method: String, path: String, token: String?, body: String?): Reply = try {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.instanceFollowRedirects = false
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("User-Agent", "SpoTEEZ-Presence-Android/${BuildConfig.VERSION_NAME}")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.encodeToByteArray()) }
            }
            val code = c.responseCode
            Reply(code, (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().decodeToString() }.orEmpty())
        } finally {
            c.disconnect()
        }
    } catch (e: IOException) {
        Reply(0)
    }
}
