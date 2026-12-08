package me.rerere.rikkahub.data.sticker

internal data class StickerGrants(
    val enabled: Boolean = false,
    val assistants: Set<String> = emptySet(),
) {
    fun allows(assistantId: String): Boolean = enabled && assistantId in assistants
}
