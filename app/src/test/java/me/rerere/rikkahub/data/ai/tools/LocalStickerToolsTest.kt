package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.sticker.StickerGrants
import me.rerere.rikkahub.data.sticker.StickerFormat
import me.rerere.rikkahub.data.sticker.StickerStorage
import me.rerere.rikkahub.ui.pages.sticker.nextPendingSticker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalStickerToolsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val stickerId = "12345678-1234-1234-1234-123456789abc"
    private val image = localStickerImage("file:///private/test.webp")
    private val listResult = listOf(UIMessagePart.Text("""{"stickers":[]}"""))

    private fun call(name: String, output: List<UIMessagePart>): UIMessagePart.Tool =
        markStickerTool(UIMessagePart.Tool("call-$name", name, "{}", output))

    @Test
    fun requiresBothGrantsAndHonorsRevocation() {
        val assistant = "assistant-a"
        assertFalse(StickerGrants().allows(assistant))
        assertFalse(StickerGrants(true).allows(assistant))
        assertFalse(StickerGrants(false, setOf(assistant)).allows(assistant))
        assertTrue(StickerGrants(true, setOf(assistant)).allows(assistant))
        assertFalse(StickerGrants(true, setOf("assistant-b")).allows(assistant))
    }

    @Test
    fun sendsOneImageAndDoesNotProduceVisibleExplanation() = runBlocking {
        val tools = stickerTools({ listResult }, { id -> image.takeIf { id == stickerId } })
        val args = Json.parseToJsonElement("""{"id":"$stickerId"}""")
        val output = tools.single { it.name == SEND_STICKER }.execute(args)
        val parts = stickerDisplayParts(call(SEND_STICKER, output))
        val tool = parts.first() as UIMessagePart.Tool
        assertTrue(tool.stickerHasNoVisibleContent())
        assertEquals(listOf(image), parts.drop(1))
        assertEquals(1, tool.output.size)
        assertTrue(tool.output.single() is UIMessagePart.Text)
        assertTrue(isTerminalStickerBatch(listOf(tool)))
    }

    @Test
    fun listIsSilentAndOrdinaryToolsAreNotHidden() {
        val list = call(LIST_STICKERS, listResult)
        assertTrue(list.stickerHasNoVisibleContent())
        assertFalse(isTerminalStickerBatch(listOf(list)))
        val ordinary = UIMessagePart.Tool("ordinary", "weather", "{}", listResult)
        assertFalse(ordinary.stickerHasNoVisibleContent())
        assertFalse(isTerminalStickerBatch(listOf(call(SEND_STICKER, stickerFailure()), ordinary)))
    }

    @Test
    fun invalidAndMissingIdsFailWithoutLoadingAnArbitraryFile() = runBlocking {
        val tools = stickerTools({ listResult }, { null })
        val tool = tools.single { it.name == SEND_STICKER }
        for (args in listOf("""{"id":"../images/secret"}""", """{"id":"$stickerId"}""", """{"id":42}""")) {
            val failure = tool.execute(Json.parseToJsonElement(args))
            assertEquals(stickerFailure(), failure)
            assertFalse(call(SEND_STICKER, failure).stickerHasNoVisibleContent())
        }
    }

    @Test
    fun importedAndEditedMetadataSurvivesReloadAndReachesToolOutput() = runBlocking {
        val root = temp.newFolder()
        var storage = StickerStorage(root).apply { load() }
        val group = storage.createGroup("日常")
        val imported = storage.importSticker("IMG_1234.gif", group.id, { byteArrayOf(1, 2, 3).inputStream() }) {
            StickerFormat.Gif
        }
        val tools = stickerTools(
            { cursor -> stickerListResult(storage.snapshotForAi(), cursor) },
            { id -> storage.forAiSend(id)?.let { image } },
        )
        val list = tools.single { it.name == LIST_STICKERS }
        val send = tools.single { it.name == SEND_STICKER }
        val empty = JsonObject(emptyMap())
        val args = buildJsonObject { put("id", imported.id) }
        assertEquals(listResult, list.execute(empty))
        assertEquals(stickerFailure(), send.execute(args))
        assertTrue(storage.forSend(imported.id).first.isFile)

        val description = "小猫举爪挥手，表示打招呼，不是告别。" + "语义补充".repeat(40)
        storage.updateSticker(imported.id, "小猫挥爪", description, listOf("猫", "你好"), group.id)
        val immediate = list.execute(empty)
        assertTrue(send.execute(args).contains(image))
        storage = StickerStorage(root).apply { load() }
        assertEquals(immediate, list.execute(empty))
        val result = list.execute(empty).single() as UIMessagePart.Text
        val expected = buildJsonObject {
            put("stickers", buildJsonArray {
                add(buildJsonObject {
                    put("id", imported.id)
                    put("name", "小猫挥爪")
                    put("group", "日常")
                    put("tags", Json.parseToJsonElement("""["猫","你好"]"""))
                    put("description", description)
                })
            })
        }
        assertEquals(expected, Json.parseToJsonElement(result.text))
        assertFalse(result.text.contains("IMG_1234"))
        assertFalse(result.text.contains(root.absolutePath))
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call(LIST_STICKERS, listOf(result))))
        assertEquals(listOf(result), (message.withoutPrivateStickerContent(true).parts.single() as UIMessagePart.Tool).output)
        assertTrue(message.withoutPrivateStickerContent(false).parts.isEmpty())
        assertTrue(send.execute(args).contains(image))

        storage.updateSticker(imported.id, "小猫挥爪", "  ", listOf("猫"), group.id)
        assertEquals(listResult, list.execute(empty))
        assertEquals(stickerFailure(), send.execute(args))
        storage.updateSticker(imported.id, "小猫挥爪", "挥手问好", emptyList(), group.id)
        storage.deleteSticker(imported.id)
        assertEquals(stickerFailure(), send.execute(args))
    }

    @Test
    fun catalogPagesContainOnlyDescribedExistingStickersAndHaveNoSpuriousCursor() = runBlocking {
        val storage = StickerStorage(temp.newFolder()).apply { load() }
        val available = mutableListOf<String>()
        repeat(19) { index ->
            val item = storage.importSticker("image.png", null, { byteArrayOf(1).inputStream() }) { StickerFormat.Png }
            if (index % 4 == 0) return@repeat // Imported by the user, but not described.
            storage.updateSticker(item.id, "表情 $index", "描述 $index", emptyList(), null)
            if (index == 1) storage.forSend(item.id).first.delete() else available += item.id
        }
        val list = stickerTools({ cursor -> stickerListResult(storage.snapshotForAi(), cursor) }, { null })
            .single { it.name == LIST_STICKERS }
        suspend fun page(args: JsonObject) =
            Json.parseToJsonElement((list.execute(args).single() as UIMessagePart.Text).text).jsonObject
        val first = page(JsonObject(emptyMap()))
        assertEquals(12, first.getValue("stickers").jsonArray.size)
        val cursor = first.getValue("next_after_id").jsonPrimitive.content
        val second = page(buildJsonObject { put("after_id", cursor) })
        val rows = first.getValue("stickers").jsonArray + second.getValue("stickers").jsonArray
        assertEquals(available.sorted(), rows.map { it.jsonObject.getValue("id").jsonPrimitive.content })
        assertTrue(rows.all { it.jsonObject.getValue("group").jsonPrimitive.content == "Ungrouped" })
        assertFalse(second.containsKey("next_after_id"))
        assertEquals(stickerFailure(), list.execute(buildJsonObject { put("after_id", "../invalid") }))
    }

    @Test
    fun reloadPreservesPendingAndCompletedDescriptionsInTheSameLibrary() {
        val root = temp.newFolder()
        val storage = StickerStorage(root).apply { load() }
        val pending = storage.importSticker("old-filename.png", null, { byteArrayOf(1).inputStream() }) { StickerFormat.Png }
        val complete = storage.importSticker("another.png", null, { byteArrayOf(2).inputStream() }) { StickerFormat.Png }
        storage.updateSticker(complete.id, "小狗", "开心地摇尾巴", listOf("开心"), null)

        val restored = StickerStorage(root).apply { load() }
        assertEquals(listOf(pending.id), restored.state.stickers.filterNot { it.hasAiDescription }.map { it.id })
        assertEquals(storage.snapshotForAi(), restored.snapshotForAi())
        assertEquals(listOf(complete.id), restored.snapshotForAi().stickers.map { it.id })
        assertTrue(restored.forSend(pending.id).first.isFile)
        assertNull(restored.forAiSend(pending.id))
    }

    @Test
    fun annotationQueueSkipsCompletedItemsAndWrapsWithinTheDisplayedGroup() {
        val storage = StickerStorage(temp.newFolder()).apply { load() }
        val all = List(4) { storage.importSticker("image.png", null, { byteArrayOf(1).inputStream() }) { StickerFormat.Png } }
        storage.updateSticker(all[1].id, "已填写", "描述", emptyList(), null)
        val visible = storage.state.stickers.take(3)
        assertEquals(all[2].id, nextPendingSticker(visible, all[0].id)?.id)
        assertEquals(all[0].id, nextPendingSticker(visible, all[2].id)?.id)
        assertNull(nextPendingSticker(visible.take(2), all[0].id))
    }

    @Test
    fun requestCopyKeepsNormalTextButNeverTheImageOrItsPath() {
        val text = UIMessagePart.Text("A normal model-authored sentence.")
        val list = call(LIST_STICKERS, listResult)
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(text, list, image))
        assertEquals(listOf(text, list), message.withoutPrivateStickerContent(true).parts)
        assertEquals(listOf(text), message.withoutPrivateStickerContent(false).parts)
        assertEquals(listOf(text, list, image), message.parts)
    }
}
