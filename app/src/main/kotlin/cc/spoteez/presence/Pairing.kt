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
data class PairedUser(
    val id: Long? = null,
    @SerialName("first_name") val firstName: String? = null,
    val username: String? = null,
)

@Serializable
data class PollReply(val token: String? = null, val user: PairedUser? = null)

/** A code waiting for "yes" in Telegram; the system may well kill us while Telegram is open. */
@Serializable
data class PendingPair(val code: String, val secret: String, val url: String, val untilSec: Long, val interval: Long)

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
    private val wallSec: () -> Long,
    private val pending: Saved<PendingPair?>,
    private val onToken: (String, PairedUser?) -> Unit,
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
            if (pair == null) {
                state.value = PairState.Failed(why(reply))
            } else {
                pending.update { PendingPair(pair.code, pair.secret, pair.url, wallSec() + pair.expiresIn, pair.interval) }
                finish()
            }
        }
    }

    /** After a restart: the person may have already confirmed. */
    fun resume() {
        if (pending.value != null) job = scope.launch { finish() }
    }

    fun cancel() {
        job?.cancel()
        pending.update { null }
        state.value = PairState.Idle
    }

    private suspend fun finish() {
        val pair = pending.value ?: return
        val end = wait(pair)
        pending.update { null }
        state.value = end
    }

    private suspend fun wait(pair: PendingPair): PairState {
        state.value = PairState.Waiting(pair.code, pair.url)
        while (true) {
            val reply = post("/pair/poll", json.encodeToString(PollBody(pair.code, pair.secret)))
            state.value = PairState.Waiting(pair.code, pair.url, offline = reply.code == 0)
            when (reply.code) {
                200 -> {
                    val body = runCatching { json.decodeFromString<PollReply>(reply.body) }.getOrNull()
                    val token = body?.token ?: return PairState.Failed(PairState.Why.SERVER)
                    // The token is given out once, so it is kept before anything else is asked.
                    onToken(token, body.user)
                    return PairState.Idle
                }
                403 -> return PairState.Failed(PairState.Why.REJECTED)
                410 -> return PairState.Failed(PairState.Why.EXPIRED)
            }
            if (wallSec() >= pair.untilSec) return PairState.Failed(PairState.Why.EXPIRED)
            delay(pair.interval.coerceIn(1, 30) * 1000)
        }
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
