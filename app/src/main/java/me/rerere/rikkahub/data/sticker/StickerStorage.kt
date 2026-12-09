package me.rerere.rikkahub.data.sticker

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.UUID

const val STICKER_FOLDER = "stickers"
const val STICKER_MANIFEST = "index.properties"

data class Sticker(
    val id: String,
    val name: String,
    val description: String = "",
    val tags: List<String> = emptyList(),
    val groupId: String? = null,
    val mimeType: String,
) {
    val hasAiDescription: Boolean get() = description.isNotBlank()
}

data class StickerGroup(val id: String, val name: String)

data class StickerLibraryState(
    val stickers: List<Sticker> = emptyList(),
    val groups: List<StickerGroup> = emptyList(),
)

class StickerNotFoundException : NoSuchElementException("Sticker not found")

internal enum class StickerFormat(val mime: String, val extension: String) {
    Jpeg("image/jpeg", "jpg"),
    Png("image/png", "png"),
    Webp("image/webp", "webp"),
    Gif("image/gif", "gif"),
}

private const val MAX_STICKERS = 256
private const val MAX_GROUPS = 48
private const val MAX_NAME = 80
private const val MAX_DESCRIPTION = 256
private const val MAX_TAG = 32
private const val MAX_TAGS = 12
private const val MAX_IMAGE_BYTES = 10L * 1024 * 1024
private const val MAX_LIBRARY_BYTES = 200L * 1024 * 1024

private val uuidPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

private fun validId(id: String): Boolean = uuidPattern.matches(id)

internal fun isStickerBackupName(name: String): Boolean = name == STICKER_MANIFEST ||
    (validId(name.substringBeforeLast('.')) && StickerFormat.entries.any { name.endsWith(".${it.extension}") })

internal class StickerStorage(private val root: File) {
    private val manifest = File(root, STICKER_MANIFEST)
    var state = StickerLibraryState()
        private set

    fun load() {
        val p = Properties()
        if (manifest.isFile) {
            require(manifest.length() <= 2L * 1024 * 1024) { "Sticker manifest is too large" }
            manifest.inputStream().buffered().use(p::load)
            require(p.getProperty("version") == "1") { "Unsupported sticker manifest version" }
        }

        fun ids(key: String, max: Int): List<String> =
            p.getProperty(key, "").split(',').filter(::validId).distinct().take(max)

        val groups = ids("groups", MAX_GROUPS).mapNotNull { id ->
            p.getProperty("group.$id.name")?.let { clean(it, MAX_NAME) }
                ?.takeIf(String::isNotEmpty)?.let { StickerGroup(id, it) }
        }
        val groupIds = groups.mapTo(mutableSetOf()) { it.id }
        val stickers = ids("stickers", MAX_STICKERS).mapNotNull { id ->
            val prefix = "sticker.$id"
            val format = StickerFormat.entries.find { it.mime == p.getProperty("$prefix.mime") }
                ?: return@mapNotNull null
            val name = clean(p.getProperty("$prefix.name", ""), MAX_NAME).ifEmpty { "Sticker" }
            val description = clean(p.getProperty("$prefix.description", ""), MAX_DESCRIPTION)
            val groupId = p.getProperty("$prefix.group")?.takeIf(groupIds::contains)
            val tags = (0 until MAX_TAGS).mapNotNull { p.getProperty("$prefix.tag.$it") }
            Sticker(id, name, description, cleanTags(tags), groupId, format.mime).takeIf {
                imageFile(it)?.let { file -> file.isFile && file.length() in 1..MAX_IMAGE_BYTES } == true
            }
        }
        state = StickerLibraryState(stickers, groups)
        root.listFiles()?.filter { it.name.startsWith(".sticker-temp-") }?.forEach(File::delete)
    }

    fun imageFile(id: String): File? = state.stickers.find { it.id == id }?.let(::imageFile)?.takeIf(File::isFile)

    fun forSend(id: String): Pair<File, Sticker> {
        val sticker = state.stickers.find { it.id == id } ?: throw StickerNotFoundException()
        return (imageFile(sticker)?.takeIf(File::isFile) ?: throw StickerNotFoundException()) to sticker
    }

    fun snapshotForAi(): StickerLibraryState = state.copy(stickers = state.stickers.filter { sticker ->
        sticker.hasAiDescription && imageFile(sticker)?.let { it.isFile && it.length() in 1..MAX_IMAGE_BYTES } == true
    })

    fun forAiSend(id: String): Pair<File, Sticker>? {
        val sticker = state.stickers.find { it.id == id && it.hasAiDescription } ?: return null
        val file = imageFile(sticker)?.takeIf { it.isFile && it.length() in 1..MAX_IMAGE_BYTES } ?: return null
        return file to sticker
    }

    fun importSticker(
        displayName: String?,
        groupId: String?,
        open: () -> InputStream,
        validate: (File) -> StickerFormat,
    ): Sticker {
        require(state.stickers.size < MAX_STICKERS) { "Sticker library is full" }
        requireGroup(groupId)
        val existingBytes = state.stickers.sumOf { imageFile(it)?.length() ?: 0 }
        val name = displayName.orEmpty().substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.')
        ensureDirectory()
        val temp = File.createTempFile(".sticker-temp-", ".image", root)
        try {
            open().buffered().use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var bytes = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        bytes += read
                        require(bytes <= MAX_IMAGE_BYTES && existingBytes + bytes <= MAX_LIBRARY_BYTES) {
                            "Sticker exceeds the size limit"
                        }
                        output.write(buffer, 0, read)
                    }
                    require(bytes > 0) { "Sticker is empty" }
                    output.fd.sync()
                }
            }
            val format = validate(temp)
            val sticker = Sticker(
                id = UUID.randomUUID().toString(),
                name = clean(name, MAX_NAME).ifBlank { "Sticker" },
                groupId = groupId,
                mimeType = format.mime,
            )
            val image = checkNotNull(imageFile(sticker))
            Files.move(temp.toPath(), image.toPath(), StandardCopyOption.ATOMIC_MOVE)
            try {
                persist(state.copy(stickers = state.stickers + sticker))
            } catch (failure: Exception) {
                image.delete()
                throw failure
            }
            return sticker
        } finally {
            temp.delete()
        }
    }

    fun updateSticker(id: String, name: String, description: String, tags: List<String>, groupId: String?) {
        requireGroup(groupId)
        require(state.stickers.any { it.id == id }) { "Sticker does not exist" }
        val sanitized = requireName(name)
        persist(state.copy(stickers = state.stickers.map {
            if (it.id == id) {
                it.copy(name = sanitized, description = clean(description, MAX_DESCRIPTION), tags = cleanTags(tags), groupId = groupId)
            } else {
                it
            }
        }))
    }

    fun deleteSticker(id: String) {
        val sticker = state.stickers.find { it.id == id } ?: throw StickerNotFoundException()
        persist(state.copy(stickers = state.stickers.filterNot { it.id == id }))
        imageFile(sticker)?.delete()
    }

    fun sortSticker(id: String, offset: Int) {
        val sticker = state.stickers.find { it.id == id } ?: throw StickerNotFoundException()
        val order = state.stickers.toMutableList()
        val from = order.indexOf(sticker)
        val candidates = order.indices.filter { order[it].groupId == sticker.groupId }
        val position = candidates.indexOf(from)
        val to = candidates[(position + offset.coerceIn(-1, 1)).coerceIn(0, candidates.lastIndex)]
        if (from != to) {
            val peer = order[to]
            order[to] = sticker
            order[from] = peer
            persist(state.copy(stickers = order))
        }
    }

    fun createGroup(name: String): StickerGroup {
        require(state.groups.size < MAX_GROUPS) { "Too many sticker groups" }
        val group = StickerGroup(UUID.randomUUID().toString(), requireName(name))
        persist(state.copy(groups = state.groups + group))
        return group
    }

    fun renameGroup(id: String, name: String) {
        require(state.groups.any { it.id == id }) { "Sticker group does not exist" }
        val label = requireName(name)
        persist(state.copy(groups = state.groups.map { if (it.id == id) it.copy(name = label) else it }))
    }

    fun sortGroup(id: String, offset: Int) {
        val groups = state.groups.toMutableList()
        val from = groups.indexOfFirst { it.id == id }
        require(from >= 0) { "Sticker group does not exist" }
        val to = (from + offset.coerceIn(-1, 1)).coerceIn(0, groups.lastIndex)
        if (from != to) {
            groups.add(to, groups.removeAt(from))
            persist(state.copy(groups = groups))
        }
    }

    fun deleteGroup(id: String) {
        require(state.groups.any { it.id == id }) { "Sticker group does not exist" }
        persist(
            state.copy(
                groups = state.groups.filterNot { it.id == id },
                stickers = state.stickers.map { if (it.groupId == id) it.copy(groupId = null) else it },
            )
        )
    }

    private fun requireGroup(groupId: String?) {
        require(groupId == null || state.groups.any { it.id == groupId }) { "Sticker group does not exist" }
    }

    private fun imageFile(sticker: Sticker): File? {
        if (!validId(sticker.id)) return null
        val format = StickerFormat.entries.find { it.mime == sticker.mimeType } ?: return null
        return File(root, "${sticker.id}.${format.extension}")
    }

    private fun ensureDirectory() {
        if (!root.isDirectory && !root.mkdirs() && !root.isDirectory) throw IOException("Could not create sticker library")
    }

    private fun persist(next: StickerLibraryState) {
        ensureDirectory()
        val p = Properties().apply {
            setProperty("version", "1")
            setProperty("stickers", next.stickers.joinToString(",") { it.id })
            setProperty("groups", next.groups.joinToString(",") { it.id })
            next.groups.forEach { setProperty("group.${it.id}.name", it.name) }
            next.stickers.forEach { sticker ->
                val prefix = "sticker.${sticker.id}"
                setProperty("$prefix.name", sticker.name)
                setProperty("$prefix.description", sticker.description)
                setProperty("$prefix.mime", sticker.mimeType)
                sticker.groupId?.let { setProperty("$prefix.group", it) }
                sticker.tags.forEachIndexed { index, tag -> setProperty("$prefix.tag.$index", tag) }
            }
        }
        val temp = File.createTempFile(".sticker-temp-", ".properties", root)
        try {
            FileOutputStream(temp).use {
                p.store(it, null)
                it.fd.sync()
            }
            Files.move(temp.toPath(), manifest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            state = next
        } finally {
            temp.delete()
        }
    }
}

private fun clean(value: String, maxLength: Int): String =
    value.filterNot(Char::isISOControl).trim().take(maxLength).let {
        if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it
    }.trim()

private fun requireName(name: String): String =
    clean(name, MAX_NAME).also { require(it.isNotEmpty()) { "Sticker name must not be blank" } }

private fun cleanTags(tags: List<String>): List<String> =
    tags.asSequence().map { clean(it, MAX_TAG) }.filter(String::isNotEmpty).distinct().take(MAX_TAGS).toList()
