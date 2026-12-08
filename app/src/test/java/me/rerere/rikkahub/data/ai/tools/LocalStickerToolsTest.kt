package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.sticker.StickerGrants
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalStickerToolsTest {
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
    fun requestCopyKeepsNormalTextButNeverTheImageOrItsPath() {
        val text = UIMessagePart.Text("A normal model-authored sentence.")
        val list = call(LIST_STICKERS, listResult)
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(text, list, image))
        assertEquals(listOf(text, list), message.withoutPrivateStickerContent(true).parts)
        assertEquals(listOf(text), message.withoutPrivateStickerContent(false).parts)
        assertEquals(listOf(text, list, image), message.parts)
    }
}
