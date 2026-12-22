package cc.spoteez.presence

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class Settings(
    val token: String? = null,
    val userId: Long? = null,
    val userName: String? = null,
    val modes: Map<String, AppMode> = emptyMap(),
    /** Apps that have already been asked about, answered or not. */
    val asked: Set<String> = emptySet(),
    /** Apps that have played something at least once. */
    val seen: Set<String> = emptySet(),
    val paused: Boolean = false,
    /** Show which game is being played; needs the usage access. */
    val games: Boolean = false,
    val musicHistory: Boolean = false,
    /** The bot passes this phone's music on to Last.fm; null until the server has told. */
    val lastfm: PhoneLastfm? = null,
    /** It was on before the phone was unlinked; the person is asked before it goes on again. */
    val askLastfm: Boolean = false,
    /** Apps whose music is not for Last.fm. */
    val noLastfm: Set<String> = Apps.scrobblesItself,
    val askedForNotices: Boolean = false,
    val sleepHintDone: Boolean = false,
    val keepAlive: Boolean = true,
    val checkUpdates: Boolean = true,
    /** The newest release seen, kept until this app is that new. */
    val update: Update? = null,
    val updateCheckedAt: Long = 0,
    val updateTold: String? = null,
) {
    fun rules(browsers: Set<String>) = Rules(
        modes, asked, paused || token == null, musicHistory, browsers, lastfm?.enabled == true, noLastfm,
        holdMusic = askLastfm || (lastfm == null && token?.startsWith(DEVICE_TOKEN) == true),
    )
}

@Serializable
data class QueuedListen(val listen: ListenBody, val pkg: String) {
    val video get() = listen.videoSource != null

    /** The person may have changed their mind since the listen was queued. */
    fun allowed(rules: Rules) = when (rules.mode(pkg)) {
        AppMode.VIDEO -> video
        AppMode.MUSIC -> !video && rules.keepsMusic(pkg, listen.app ?: pkg)
        AppMode.BROWSER -> video || rules.keepsMusic(pkg, listen.app ?: pkg)
        AppMode.OFF, null -> false
    }
}

/** The status last accepted by the server, kept so that it can be taken down after the app was killed. */
@Serializable
data class Delivered(val artist: String, val title: String, val videoSource: String? = null)

val json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = false
}

/** A value kept in memory and in a file; safe to update from any thread. */
class Saved<T>(private val file: File, private val serializer: KSerializer<T>, default: T) {
    private val draft = File(file.path + ".new")
    private val state = MutableStateFlow(
        runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(default),
    )
    val flow: StateFlow<T> = state.asStateFlow()
    val value: T get() = state.value

    @Synchronized
    fun update(change: (T) -> T) {
        val new = change(state.value)
        if (new == state.value) return
        state.value = new
        try {
            FileOutputStream(draft).use {
                it.write(json.encodeToString(serializer, new).encodeToByteArray())
                it.fd.sync()
            }
            Files.move(draft.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (e: IOException) {
            draft.delete()
        }
    }
}

class Store(context: Context) {
    private val dir = context.noBackupFilesDir
    val settings = Saved(File(dir, "settings.json"), Settings.serializer(), Settings())
    val queue = Saved(
        File(dir, "queue.json"),
        kotlinx.serialization.builtins.ListSerializer(QueuedListen.serializer()),
        emptyList(),
    )
    val counted = Saved(
        File(dir, "counted.json"), kotlinx.serialization.builtins.ListSerializer(Counted.serializer()), emptyList(),
    )
    val pairing = Saved(File(dir, "pairing.json"), PendingPair.serializer().nullable, null)
    /** Tokens of accounts this phone has left while offline; the bot still has to be told. */
    val leaving = Saved(File(dir, "leaving.json"), kotlinx.serialization.builtins.ListSerializer(kotlinx.serialization.serializer<String>()), emptyList())
    val delivered = Saved(
        File(dir, "status.json"), kotlinx.serialization.builtins.ListSerializer(Delivered.serializer()), emptyList(),
    )
}
