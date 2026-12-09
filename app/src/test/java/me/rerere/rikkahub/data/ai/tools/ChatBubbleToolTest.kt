package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.sticker.StickerGrants
import me.rerere.rikkahub.ui.components.message.MessagePartBlock
import me.rerere.rikkahub.ui.components.message.groupMessageParts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBubbleToolTest {
    private val id = "12345678-1234-1234-1234-123456789abc"
    private val image = localStickerImage("file:///private/sticker.gif")

    private fun call(output: List<UIMessagePart>) =
        markBubbleTool(UIMessagePart.Tool("test", SEND_CHAT_BUBBLES, "{}", output))

    @Test
    fun gatedOffByDefaultAndRevocationBeforeExecutionRejects() = runBlocking {
        var enabled = StickerGrants().splitReplies
        assertFalse(enabled)
        val tool = chatBubbleTool({ enabled }, null)
        val input = Json.parseToJsonElement("""{"parts":[{"text":"first"},{"text":"second"}]}""")
        assertEquals(stickerFailure(), tool.execute(input))
        enabled = true
        assertTrue(call(tool.execute(input)).bubblesSucceeded())
        enabled = false
        assertEquals(stickerFailure(), tool.execute(input))
    }

    @Test
    fun twoBubblesPreserveNewlinesAndAreSeparatelyRenderableWithoutAToolCard() = runBlocking {
        val input = Json.parseToJsonElement("""{"parts":[{"text":"first\n\n- List"},{"text":"second"}]}""")
        val tool = call(chatBubbleTool({ true }, null).execute(input))
        val parts = bubbleDisplayParts(tool)
        val visible = parts.groupMessageParts().map { (it as MessagePartBlock.ContentBlock).part as UIMessagePart.Text }
        assertEquals(listOf("first\n\n- List", "second"), visible.map { it.text })
        assertTrue(visible.all { it.isChatBubbleText() })
        assertFalse(UIMessagePart.Text("ordinary\n\ntext").isChatBubbleText())
        assertTrue(isTerminalBubbleBatch(listOf(tool)))
        assertFalse(isTerminalBubbleBatch(listOf(tool, UIMessagePart.Tool("net", "weather", "{}"))))
    }

    @Test
    fun oneAuthorizedStickerIsInsertedInOrderAndSurvivesSerialization() = runBlocking {
        val input = Json.parseToJsonElement("""{"parts":[{"text":"one"},{"sticker_id":"$id"},{"text":"two"}]}""")
        val tool = chatBubbleTool({ true }, { requested -> image.takeIf { requested == id } })
        val display = bubbleDisplayParts(call(tool.execute(input)))
        val codec = ListSerializer(UIMessagePart.serializer())
        val restored = Json.decodeFromString(codec, Json.encodeToString(codec, display))
        assertEquals(display, restored)
        assertEquals("one", (restored[1] as UIMessagePart.Text).text)
        assertEquals(image, restored[2])
        assertEquals("two", (restored[3] as UIMessagePart.Text).text)
        assertEquals(1, (restored[0] as UIMessagePart.Tool).output.size)
    }

    @Test
    fun stickerIsRejectedWithoutAuthorizationOrForInvalidIdWithoutPartialBubbles() = runBlocking {
        val input = Json.parseToJsonElement("""{"parts":[{"text":"one"},{"sticker_id":"$id"},{"text":"two"}]}""")
        assertEquals(stickerFailure(), chatBubbleTool({ true }, null).execute(input))
        var called = 0
        val tool = chatBubbleTool({ true }, { called++; null })
        val invalid = Json.parseToJsonElement("""{"parts":[{"text":"one"},{"sticker_id":"../private.png"},{"text":"two"}]}""")
        assertEquals(stickerFailure(), tool.execute(invalid))
        assertEquals(0, called)
        assertEquals(stickerFailure(), tool.execute(input))
        assertEquals(1, called)
    }

    @Test
    fun invalidOrOverlongBatchDoesNotPublishAnyContent() = runBlocking {
        val tool = chatBubbleTool({ true }, null)
        val max = "a".repeat(6000)
        for (input in listOf(
            """{"parts":[{"text":"one"}]}""",
            """{"parts":[{"text":" "},{"text":"two"}]}""",
            """{"parts":[{"text":"$max"},{"text":"two"}]}""",
            """{"parts":[{"text":"one","other":1},{"text":"two"}]}""",
        )) {
            val rejected = call(tool.execute(Json.parseToJsonElement(input)))
            assertEquals(stickerFailure(), rejected.output)
            assertEquals(listOf(rejected), bubbleDisplayParts(rejected))
            assertFalse(isTerminalBubbleBatch(listOf(rejected)))
        }
    }
}
