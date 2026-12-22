package cc.spoteez.presence

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class PairBody(
    @SerialName("device_name") val deviceName: String,
    val os: String,
    @SerialName("app_version") val appVersion: String,
)

@Serializable
data class PairReply(
    val code: String, val secret: String, val url: String,
    @SerialName("expires_in") val expiresIn: Long = 600, val interval: Long = 2,
)

@Serializable
data class PollBody(val code: String, val secret: String)

@Serializable
data class PollReply(val token: String? = null)

sealed interface PairState {
    data object Idle : PairState
    data object Starting : PairState
    data class Waiting(val code: String, val url: String, val offline: Boolean = false) : PairState
    data class Failed(val why: Why) : PairState

    enum class Why { NETWORK, SERVER, NOT_READY, TOO_OFTEN, REJECTED, EXPIRED }
}

/** Connecting through the bot: we show a code, the person confirms it in Telegram, we get a token. */
class Pairing(
    private val http: Http,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val onToken: suspend (String) -> Boolean,
) {
    val state = MutableStateFlow<PairState>(PairState.Idle)
    private var job: Job? = null

    fun start(deviceName: String, version: String) {
        job?.cancel()
        state.value = PairState.Starting
        job = scope.launch {
            val name = deviceName.trim().take(64).trim().ifEmpty { "Android" }
            val reply = post("/pair", json.encodeToString(PairBody(name, "android", version)))
            val pair = if (reply.ok) runCatching { json.decodeFromString<PairReply>(reply.body) }.getOrNull() else null
            state.value = if (pair == null) PairState.Failed(why(reply)) else wait(pair)
        }
    }

    fun cancel() {
        job?.cancel()
        state.value = PairState.Idle
    }

    private suspend fun wait(pair: PairReply): PairState {
        val until = clock() + pair.expiresIn * 1000
        state.value = PairState.Waiting(pair.code, pair.url)
        while (clock() < until) {
            delay(pair.interval.coerceIn(1, 30) * 1000)
            val reply = post("/pair/poll", json.encodeToString(PollBody(pair.code, pair.secret)))
            state.value = PairState.Waiting(pair.code, pair.url, offline = reply.code == 0)
            when (reply.code) {
                200 -> {
                    val token = runCatching { json.decodeFromString<PollReply>(reply.body).token }.getOrNull()
                    return if (token != null && onToken(token)) PairState.Idle else PairState.Failed(PairState.Why.SERVER)
                }
                403 -> return PairState.Failed(PairState.Why.REJECTED)
                410 -> return PairState.Failed(PairState.Why.EXPIRED)
            }
        }
        return PairState.Failed(PairState.Why.EXPIRED)
    }

    private fun why(reply: Reply) = when {
        reply.code == 0 -> PairState.Why.NETWORK
        reply.code == 429 -> PairState.Why.TOO_OFTEN
        // The bot has not learned about phones yet.
        reply.error == "bad_os" -> PairState.Why.NOT_READY
        else -> PairState.Why.SERVER
    }

    private suspend fun post(path: String, body: String) = withContext(io) { http.send("POST", path, null, body) }
}
