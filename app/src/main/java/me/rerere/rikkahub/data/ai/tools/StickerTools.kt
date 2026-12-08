package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

internal const val LIST_STICKERS = "list_stickers"
internal const val SEND_STICKER = "send_sticker"
private const val STICKER_MARKER = "huadeng_local_sticker"
private const val STICKER_RESULT = "huadeng_sticker_result"
internal val STICKER_TOOL_NAMES = setOf(LIST_STICKERS, SEND_STICKER)

internal fun isLocalSticker(part: UIMessagePart.Image): Boolean =
    part.metadata?.get(STICKER_MARKER) == JsonPrimitive(true)

internal fun localStickerImage(uri: String): UIMessagePart.Image =
    UIMessagePart.Image(uri, buildJsonObject { put(STICKER_MARKER, true) })

internal fun nativeStickerTool(tool: UIMessagePart.Tool): Boolean =
    tool.toolName in STICKER_TOOL_NAMES && tool.metadata?.get(STICKER_RESULT) == JsonPrimitive(true)

internal fun markStickerTool(tool: UIMessagePart.Tool): UIMessagePart.Tool =
    tool.copy(metadata = JsonObject(tool.metadata.orEmpty() + (STICKER_RESULT to JsonPrimitive(true))))

internal fun UIMessagePart.Tool.stickerSucceeded(): Boolean =
    output.firstOrNull() == UIMessagePart.Text("""{"ok":true}""") ||
        (toolName == LIST_STICKERS && (output.firstOrNull() as? UIMessagePart.Text)?.text
            ?.startsWith("""{"stickers":""") == true)

internal fun stickerFailure(): List<UIMessagePart> =
    listOf(UIMessagePart.Text("""{"ok":false}"""))

internal fun stickerTools(
    list: suspend (String?) -> List<UIMessagePart>,
    send: suspend (String) -> UIMessagePart.Image?,
): List<Tool> = listOf(
    Tool(
        name = LIST_STICKERS,
        description = "List imported stickers by ID, name, group, tags and description. Optional after_id continues the list.",
        parameters = {
            InputSchema.Obj(buildJsonObject {
                put("after_id", buildJsonObject { put("type", "string") })
            })
        },
        execute = { args ->
            val raw = (args as? JsonObject)?.get("after_id")
            val cursor = (raw as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            if (raw != null && (cursor == null || !validStickerId(cursor))) stickerFailure() else list(cursor)
        },
    ),
    Tool(
        name = SEND_STICKER,
        description = "Send one imported sticker by ID to the current chat. Returns success or failure.",
        parameters = {
            InputSchema.Obj(
                buildJsonObject {
                    put("id", buildJsonObject { put("type", "string") })
                },
                required = listOf("id"),
            )
        },
        execute = { args ->
            val id = (((args as? JsonObject)?.get("id")) as? JsonPrimitive)
                ?.takeIf { it.isString }?.contentOrNull
            val image = if (id != null && validStickerId(id)) send(id) else null
            if (image == null) stickerFailure() else listOf(UIMessagePart.Text("""{"ok":true}"""), image)
        },
    ),
)

private fun validStickerId(id: String): Boolean =
    id.length == 36 && runCatching { java.util.UUID.fromString(id).toString() == id }.getOrDefault(false)

/** Move the local image out of the model tool result into the rendered message exactly once. */
internal fun stickerDisplayParts(tool: UIMessagePart.Tool): List<UIMessagePart> {
    if (!nativeStickerTool(tool)) return listOf(tool)
    val images = tool.output.filterIsInstance<UIMessagePart.Image>().filter(::isLocalSticker)
    return listOf(tool.copy(output = tool.output - images.toSet())) + images.take(1)
}

/** Request copy only. Even when granted, attachments never go back as pixels or file paths. */
internal fun UIMessage.withoutPrivateStickerContent(allowed: Boolean): UIMessage {
    val filtered = parts.mapNotNull { part ->
        when {
            part is UIMessagePart.Image && isLocalSticker(part) -> null
            part is UIMessagePart.Tool && nativeStickerTool(part) && !allowed -> null
            else -> part
        }
    }
    return if (filtered == parts) this else copy(parts = filtered)
}

internal fun UIMessagePart.Tool.stickerHasNoVisibleContent(): Boolean =
    nativeStickerTool(this) && !isPending && (!isExecuted || stickerSucceeded())

internal fun isTerminalStickerBatch(executed: List<UIMessagePart.Tool>): Boolean =
    executed.any { nativeStickerTool(it) && it.toolName == SEND_STICKER } &&
        executed.all(::nativeStickerTool)
