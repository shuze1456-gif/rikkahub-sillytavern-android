package me.rerere.rikkahub.data.sticker

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class StickerImportResult(val imported: Int, val failed: Int)

class StickerRepository(context: Context) {
    private val app = context.applicationContext
    private val storage = StickerStorage(File(app.filesDir, STICKER_FOLDER))
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(StickerLibraryState())
    val state = mutableState.asStateFlow()
    private var loaded = false

    suspend fun refresh() = access { Unit }

    suspend fun imageFile(id: String): File? = access { storage.imageFile(id) }

    suspend fun listForAi(): StickerLibraryState = access { storage.snapshotForAi() }

    suspend fun <T> withStickerForSend(id: String, send: suspend (File, Sticker) -> T): T = access {
        val (file, sticker) = storage.forSend(id)
        send(file, sticker)
    }

    suspend fun <T> withAiStickerForSend(id: String, send: suspend (File, Sticker) -> T?): T? = access {
        val (file, sticker) = storage.forAiSend(id) ?: return@access null
        send(file, sticker)
    }

    suspend fun importSticker(uri: Uri, groupId: String? = null): Sticker = access { importDocument(uri, groupId) }

    suspend fun importStickers(uris: List<Uri>, groupId: String? = null): StickerImportResult = access {
        val unique = uris.distinct()
        var count = 0
        for (uri in unique.take(256)) {
            currentCoroutineContext().ensureActive()
            try {
                importDocument(uri, groupId)
                count++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // One bad document does not discard the other imported stickers.
            }
        }
        StickerImportResult(count, unique.size - count)
    }

    suspend fun updateSticker(id: String, name: String, description: String, tags: List<String>, groupId: String?) =
        access { storage.updateSticker(id, name, description, tags, groupId) }

    suspend fun deleteSticker(id: String) = access { storage.deleteSticker(id) }

    suspend fun sortSticker(id: String, offset: Int) = access { storage.sortSticker(id, offset) }

    suspend fun createGroup(name: String): StickerGroup = access { storage.createGroup(name) }

    suspend fun renameGroup(id: String, name: String) = access { storage.renameGroup(id, name) }

    suspend fun sortGroup(id: String, offset: Int) = access { storage.sortGroup(id, offset) }

    suspend fun deleteGroup(id: String) = access { storage.deleteGroup(id) }

    private fun importDocument(uri: Uri, groupId: String?): Sticker {
        require(uri.scheme == ContentResolver.SCHEME_CONTENT) { "Choose an image through the system picker" }
        val resolver = app.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return storage.importSticker(
            displayName = name,
            groupId = groupId,
            open = { resolver.openInputStream(uri) ?: throw IOException("Could not open selected image") },
            validate = ::validateImage,
        )
    }

    private suspend fun <T> access(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!loaded) {
                storage.load()
                loaded = true
            }
            try {
                block()
            } finally {
                mutableState.value = storage.state
            }
        }
    }

    private fun validateImage(file: File): StickerFormat {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        val format = StickerFormat.entries.find { it.mime == options.outMimeType }
        require(
            format != null && options.outWidth in 1..4096 && options.outHeight in 1..4096 &&
                options.outWidth.toLong() * options.outHeight <= 12_000_000,
        ) { "Unsupported or oversized sticker image" }
        val sample = BitmapFactory.Options().apply {
            inSampleSize = when (maxOf(options.outWidth, options.outHeight)) {
                in 2049..4096 -> 4
                in 1025..2048 -> 2
                else -> 1
            }
        }
        requireNotNull(BitmapFactory.decodeFile(file.absolutePath, sample)) { "Undecodable image" }.recycle()
        return format
    }
}
