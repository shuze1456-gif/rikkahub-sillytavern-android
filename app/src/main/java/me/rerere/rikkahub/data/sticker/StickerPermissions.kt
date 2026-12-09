package me.rerere.rikkahub.data.sticker

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** No grants in an app backup or an imported assistant card. */
internal class StickerPermissions(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "sticker-permissions-v1"))
    private val lock = Mutex()
    private val mutable = MutableStateFlow(StickerGrants())
    val state = mutable.asStateFlow()
    private var initialized = false

    suspend fun load() = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!initialized) {
                mutable.value = runCatching {
                    val lines = file.readFully().decodeToString().lineSequence().toList()
                    StickerGrants(
                        enabled = lines.firstOrNull() == "enabled",
                        assistants = lines.drop(1).filter {
                            runCatching { java.util.UUID.fromString(it).toString() == it }.getOrDefault(false)
                        }.toSet(),
                        splitReplies = "split-replies" in lines.drop(1),
                    )
                }.getOrDefault(StickerGrants())
                initialized = true
            }
        }
    }

    suspend fun setSplitReplies(enabled: Boolean) = update { it.copy(splitReplies = enabled) }

    suspend fun setGlobal(enabled: Boolean) = update { it.copy(enabled = enabled) }

    suspend fun setAssistant(id: String, enabled: Boolean) =
        update { it.copy(assistants = if (enabled) it.assistants + id else it.assistants - id) }

    private suspend fun update(transform: (StickerGrants) -> StickerGrants) {
        load()
        withContext(Dispatchers.IO) {
            lock.withLock {
                val next = transform(mutable.value)
                val stream = file.startWrite()
                try {
                    val flag = if (next.enabled) "enabled" else "disabled"
                    val options = if (next.splitReplies) listOf("split-replies") else emptyList()
                    stream.write((listOf(flag) + next.assistants.sorted() + options).joinToString("\n").encodeToByteArray())
                    file.finishWrite(stream)
                    mutable.value = next
                } catch (e: Exception) {
                    file.failWrite(stream)
                    throw e
                }
            }
        }
    }
}
