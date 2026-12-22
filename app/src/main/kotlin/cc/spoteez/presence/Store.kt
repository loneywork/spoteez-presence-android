package cc.spoteez.presence

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class Settings(
    val token: String? = null,
    val userName: String? = null,
    val modes: Map<String, AppMode> = emptyMap(),
    /** Apps that have already been asked about, answered or not. */
    val asked: Set<String> = emptySet(),
    /** Apps that have played something at least once. */
    val seen: Set<String> = emptySet(),
    val paused: Boolean = false,
    val musicHistory: Boolean = false,
    /** null: decide by the phone, see KeepAlive.neededByDefault. */
    val keepAlive: Boolean? = null,
) {
    val rules get() = Rules(modes, asked, paused || token == null, musicHistory)
}

@Serializable
data class QueuedListen(val listen: ListenBody, val video: Boolean)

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
}
