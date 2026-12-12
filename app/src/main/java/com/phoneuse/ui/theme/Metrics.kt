package com.phoneuse.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * One set of sizes for every surface that is not the chat's own list: the result cards, the floating sheet's cards,
 * the dock's chips, the share sheet and the message peek. They were each a number of their own before (20, 22, 24, 26),
 * which read as three different designs on one screen; the dock keeps its 26 because it is the outer frame, and
 * everything inside it is these.
 */
object PuMetrics {
    /** A card: results, a receipt, the share sheet, the peek. */
    val CARD_RADIUS = 20.dp

    /** The dock's outer frame (a little rounder, as it sits over the app). */
    val DOCK_RADIUS = 26.dp

    /** A chip or pill inside a card: half its height, so it is a stadium. */
    val CHIP_HEIGHT = 34.dp

    /** A card's action row button. */
    val BUTTON_HEIGHT = 44.dp

    /** The gap between a surface's edge and its content. */
    val CARD_PAD = 16.dp

    val cardShape: RoundedCornerShape get() = RoundedCornerShape(CARD_RADIUS)

    val chipShape: RoundedCornerShape get() = RoundedCornerShape(CHIP_HEIGHT / 2)
}
