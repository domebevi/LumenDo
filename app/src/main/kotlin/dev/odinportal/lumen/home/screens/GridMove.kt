package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.input.InputAction

/**
 * Selene's grid move: null at an edge (nothing moves: Selene dropped the shake, it read as a fault). Down from a full row
 * onto a shorter last row lands on its last tile. LumenDo: kept from the Captures screen when Captures went (2026-12-20).
 */
fun gridMove(index: Int, action: InputAction, count: Int, columns: Int): Int? {
    if (count == 0) return null
    val row = index / columns
    val lastRow = (count - 1) / columns
    return when (action) {
        InputAction.LEFT -> if (index % columns > 0) index - 1 else null
        InputAction.RIGHT -> if (index % columns < columns - 1 && index + 1 < count) index + 1 else null
        InputAction.UP -> if (row > 0) index - columns else null
        InputAction.DOWN -> if (row < lastRow) minOf(index + columns, count - 1) else null
        else -> null
    }
}
