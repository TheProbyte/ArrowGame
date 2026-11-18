package com.theprobyte.arrowgame

/** Strict monochrome; the only colour is the brief red flash on a blocking arrow. */
object Palette {
    const val BG = 0xFF000000.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val TEXT_DIM = 0xFF8A8A8A.toInt()
    const val TEXT_FAINT = 0xFF4A4A4A.toInt()
    const val LINE = 0x40FFFFFF
    const val LINE_FAINT = 0x1FFFFFFF
    const val SCRIM = 0xE6000000.toInt()
    const val BUMP = 0xFFFF3B3B.toInt()
    /** Soft gold, reserved for perfect clears. */
    const val GOLD = 0xFFE9C46A.toInt()
    /** Deeper gold for stars drawn on white. */
    const val GOLD_DEEP = 0xFFB8862B.toInt()
}
