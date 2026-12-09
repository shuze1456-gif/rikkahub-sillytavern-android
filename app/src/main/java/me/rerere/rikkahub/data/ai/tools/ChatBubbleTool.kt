package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart

internal const val SEND_CHAT_BUBBLES = "send_chat_bubbles"
private const val BUBBLE_CALL = "huadeng_chat_bubbles_tool"
private const val BUBBLE_TEXT = "huadeng_chat_bubble_text"
private const val OK = """{"ok":true}"""
private const val MAX_PARTS = 6
private const val MAX_CHARS = 6000

internal fun nativeBubbleTool(part: UIMessagePart.Tool): Boolean =
    part.toolName == SEND_CHAT_BUBBLES && part.metadata?.get(BUBBLE_CALL) == JsonPrimitive(true)

internal fun markBubbleTool(part: UIMessagePart.Tool): UIMessagePart.Tool =
    part.copy(metadata = JsonObject(part.metadata.orEmpty() + (BUBBLE_CALL to JsonPrimitive(true))))

internal fun UIMessagePart.Text.isChatBubbleText(): Boolean = metadata?.get(BUBBLE_TEXT) == JsonPrimitive(true)

internal fun UIMessagePart.Tool.bubblesSucceeded(): Boolean =
    nativeBubbleTool(this) && (output.firstOrNull() as? UIMessagePart.Text)?.text == OK

internal fun UIMessagePart.Tool.bubbleToolIsSilent(): Boolean =
    nativeBubbleTool(this) && !isPending && (!isExecuted || bubblesSucceeded())

/** Persist the acknowledgement and normal message parts separately, in supplied order. */
internal fun bubbleDisplayParts(tool: UIMessagePart.Tool): List<UIMessagePart> =
    if (!tool.bubblesSucceeded()) listOf(tool)
    else listOf(tool.copy(output = tool.output.take(1))) + tool.output.drop(1)

internal fun isTerminalBubbleBatch(tools: List<UIMessagePart.Tool>): Boolean =
    tools.any { it.bubblesSucceeded() } &&
        tools.all { it.bubblesSucceeded() || nativeStickerTool(it) }

private fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun chatBubbleTool(
    allowed: () -> Boolean,
    sendSticker: (suspend (String) -> UIMessagePart.Image?)?,
): Tool = Tool(
    name = SEND_CHAT_BUBBLES,
    description = "Deliver one reply as two to six ordered chat bubbles when separate messages read more naturally. " +
        "Each text item is one bubble; line breaks stay inside it. Use this instead of repeating the same text in the normal reply." +
        if (sendSticker != null) " Optionally place one sticker between text items by choosing a suitable ID from list_stickers." else "",
    parameters = {
        InputSchema.Obj(
            buildJsonObject {
                put("parts", buildJsonObject {
                    put("type", "array")
                    put("minItems", 2)
                    put("maxItems", MAX_PARTS)
                    put("items", buildJsonObject {
                        put("type", "object")
                        put("additionalProperties", false)
                        put("properties", buildJsonObject {
                            put("text", buildJsonObject {
                                put("type", "string")
                                put("description", "One complete text bubble. Markdown and line breaks are preserved.")
                            })
                            if (sendSticker != null) put("sticker_id", buildJsonObject {
                                put("type", "string")
                                put("description", "One suitable listed sticker UUID, between two text items. Never a file or URL.")
                            })
                        })
                        if (sendSticker == null) put("required", buildJsonArray { add(JsonPrimitive("text")) })
                    })
                })
            },
            required = listOf("parts"),
        )
    },
    execute = send@{ args ->
        if (!allowed()) return@send stickerFailure()
        val entries = (args as? JsonObject)?.takeIf { it.keys == setOf("parts") }?.get("parts") as? JsonArray
            ?: return@send stickerFailure()
        if (entries.size !in 2..MAX_PARTS) return@send stickerFailure()
        val textParts = mutableListOf<UIMessagePart>()
        var stickerIndex: Int? = null
        var stickerId: String? = null
        var characters = 0
        entries.forEachIndexed { index, input ->
            val item = input as? JsonObject ?: return@send stickerFailure()
            when (item.keys) {
                setOf("text") -> {
                    val text = item.string("text")?.takeIf { it.isNotBlank() } ?: return@send stickerFailure()
                    if (text.length > MAX_CHARS - characters) return@send stickerFailure()
                    characters += text.length
                    textParts.add(UIMessagePart.Text(text, buildJsonObject { put(BUBBLE_TEXT, true) }))
                }
                setOf("sticker_id") -> {
                    if (sendSticker == null || stickerIndex != null || index == 0 || index == entries.lastIndex) {
                        return@send stickerFailure()
                    }
                    stickerId = item.string("sticker_id")?.takeIf(::validStickerId) ?: return@send stickerFailure()
                    stickerIndex = index
                }
                else -> return@send stickerFailure()
            }
        }
        if (!allowed()) return@send stickerFailure()
        stickerIndex?.let { index ->
            val image = stickerId?.let { sendSticker?.invoke(it) }?.takeIf(::isLocalSticker)
                ?: return@send stickerFailure()
            textParts.add(index, image)
        }
        listOf(UIMessagePart.Text(OK)) + textParts
    },
)
