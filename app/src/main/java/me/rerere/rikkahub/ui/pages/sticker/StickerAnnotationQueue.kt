package me.rerere.rikkahub.ui.pages.sticker

import me.rerere.rikkahub.data.sticker.Sticker

/** Advance in the current group or all-stickers order, wrapping once without revisiting this item. */
internal fun nextPendingSticker(stickers: List<Sticker>, currentId: String): Sticker? {
    val start = stickers.indexOfFirst { it.id == currentId } + 1
    return (stickers.drop(start).asSequence() + stickers.take(start).asSequence())
        .firstOrNull { it.id != currentId && !it.hasAiDescription }
}
