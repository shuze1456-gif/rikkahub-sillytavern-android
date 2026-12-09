package me.rerere.rikkahub.data.sticker

internal data class StickerGrants(
    val enabled: Boolean = false,
    val assistants: Set<String> = emptySet(),
    val splitReplies: Boolean = false,
) {
    fun allows(assistantId: String): Boolean = enabled && assistantId in assistants
}
