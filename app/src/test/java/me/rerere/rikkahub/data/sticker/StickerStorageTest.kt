package me.rerere.rikkahub.data.sticker

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StickerStorageTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun reopensSameIdsMetadataAndImageBytesAndRestoresGroupOrder() {
        val directory = temp.newFolder()
        val storage = open(directory)
        val first = storage.createGroup("常用")
        val second = storage.createGroup("别的")
        val sticker = importImage(storage, first.id)
        storage.updateSticker(sticker.id, "小猫", "打招呼", listOf("猫", " 猫 ", "可爱"), second.id)
        storage.renameGroup(second.id, "想念")
        storage.sortGroup(second.id, -1)

        val reloaded = open(directory)
        assertEquals(listOf(second.id, first.id), reloaded.state.groups.map { it.id })
        assertEquals("想念", reloaded.state.groups.first().name)
        val (image, item) = reloaded.forSend(sticker.id)
        assertEquals(sticker.id, item.id)
        assertEquals("小猫", item.name)
        assertEquals("打招呼", item.description)
        assertEquals(listOf("猫", "可爱"), item.tags)
        assertEquals(second.id, item.groupId)
        assertEquals("image/png", item.mimeType)
        assertArrayEquals(byteArrayOf(1, 2, 3), image.readBytes())
    }

    @Test
    fun groupDeletionMovesStickersWithoutDeletingTheirLocalFiles() {
        val storage = open()
        val group = storage.createGroup("Group")
        val sticker = importImage(storage, group.id)
        storage.deleteGroup(group.id)
        assertTrue(storage.state.groups.isEmpty())
        assertNull(storage.state.stickers.single().groupId)
        assertTrue(storage.forSend(sticker.id).first.exists())
    }

    @Test
    fun stickerSortMovesOnlyWithinItsGroup() {
        val storage = open()
        val group = storage.createGroup("Group")
        val one = importImage(storage, group.id)
        val ungrouped = importImage(storage)
        val two = importImage(storage, group.id)
        storage.sortSticker(two.id, -1)
        assertEquals(listOf(two.id, ungrouped.id, one.id), storage.state.stickers.map { it.id })
    }

    @Test
    fun deletionNeverTouchesOriginalAndInvalidIdsCannotOpenFiles() {
        val original = temp.newFile("original.png").apply { writeBytes(byteArrayOf(7, 8)) }
        val storage = open()
        val sticker = storage.importSticker(original.name, null, original::inputStream) { StickerFormat.Png }
        val image = storage.forSend(sticker.id).first
        for (invalid in listOf("", original.absolutePath, image.name, "../" + image.name, "https://example.com/a.png")) {
            assertThrows(StickerNotFoundException::class.java) { storage.forSend(invalid) }
        }
        storage.deleteSticker(sticker.id)
        assertArrayEquals(byteArrayOf(7, 8), original.readBytes())
        assertFalse(image.exists())
        assertThrows(StickerNotFoundException::class.java) { storage.forSend(sticker.id) }
    }

    @Test
    fun nativeBackupCopiesTheFlatManifestAndStableFilesWithNoTemporaryEntries() {
        val source = temp.newFolder()
        val storage = open(source)
        val group = storage.createGroup("群组")
        val sticker = importImage(storage, group.id)
        val image = storage.forSend(sticker.id).first
        assertFalse(isStickerBackupName(".sticker-temp-123.image"))
        assertFalse(isStickerBackupName("../" + image.name))
        assertFalse(isStickerBackupName(image.name + ".exe"))
        assertFalse(isStickerBackupName("anything.webp"))

        val restored = temp.newFolder()
        source.listFiles().orEmpty().filter { isStickerBackupName(it.name) }.forEach {
            it.copyTo(File(restored, it.name))
        }
        val reloaded = open(restored)
        assertEquals(storage.state, reloaded.state)
        assertArrayEquals(image.readBytes(), reloaded.forSend(sticker.id).first.readBytes())
    }

    @Test
    fun invalidImportDoesNotPublishOrLeaveTemporaryBytes() {
        val directory = temp.newFolder()
        val storage = open(directory)
        assertThrows(IllegalArgumentException::class.java) {
            storage.importSticker("not-a-picture.png", null, { byteArrayOf(3).inputStream() }) {
                throw IllegalArgumentException("Invalid image")
            }
        }
        assertTrue(storage.state.stickers.isEmpty())
        assertTrue(directory.listFiles().orEmpty().isEmpty())
    }

    private fun open(root: File = temp.newFolder()) = StickerStorage(root).apply { load() }

    private fun importImage(storage: StickerStorage, groupId: String? = null): Sticker =
        storage.importSticker("file.png", groupId, { byteArrayOf(1, 2, 3).inputStream() }) { StickerFormat.Png }
}
