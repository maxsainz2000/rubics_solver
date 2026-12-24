package com.offlinecube.solver.core.cube

/**
 * A single Half-Turn Metric (HTM) face move.
 *
 * [face] names the physical face turned; [amount] is measured looking directly at that face
 * from outside the cube.
 */
data class Move(
    val face: FaceId,
    val amount: TurnAmount,
) {
    /** Standard Singmaster notation, e.g. `"R"`, `"U'"`, `"F2"`. */
    val singmaster: String get() = "${face.notation}${amount.suffix}"

    /** The inverse move satisfying `m` followed by `m.inverse` equals identity. */
    val inverse: Move
        get() = when (amount) {
            TurnAmount.CW_90 -> Move(face, TurnAmount.CCW_90)
            TurnAmount.CCW_90 -> Move(face, TurnAmount.CW_90)
            TurnAmount.HALF_180 -> this
        }

    /** Returns the Singmaster token expressed relative to the user's holding [anchor]. */
    fun gripSingmaster(anchor: OrientationAnchor): String {
        val gripFace = anchor.physicalToCanonical(face)
        return "${gripFace.notation}${amount.suffix}"
    }

    /** Formats a user-facing instruction using the user's holding [anchor] and [palette]. */
    fun plainEnglish(anchor: OrientationAnchor, palette: ColorPalette): String {
        val relativeLabel = when (face) {
            anchor.top -> "Top"
            anchor.bottom -> "Bottom"
            anchor.front -> "Front"
            anchor.back -> "Back"
            anchor.right -> "Right"
            anchor.left -> "Left"
            else -> face.notation
        }
        val colorName = palette.colorNames[face]
        return if (colorName != null) {
            "Turn $relativeLabel ($colorName) face ${amount.plainAction}"
        } else {
            "Turn $relativeLabel face ${amount.plainAction}"
        }
    }

    /** Stable index in `0..17` matching [ALL_18] (`face.index * 3 + amount.ordinal`). */
    val index: Int get() = face.index * 3 + amount.ordinal

    override fun toString(): String = singmaster

    companion object {
        /** All 18 Half-Turn Metric moves ordered by [FaceId] then [TurnAmount]. */
        val ALL_18: List<Move> = FaceId.entries.flatMap { face ->
            TurnAmount.entries.map { amount -> Move(face, amount) }
        }

        /** Parses a single Singmaster move token such as `"R"`, `"U'"`, `"F2"`, or `"L’"`. */
        fun parse(token: String): Move {
            val trimmed = token.trim()
            require(trimmed.length in 1..2) { "Invalid move token: '$token'" }
            val face = FaceId.fromNotation(trimmed[0])
            val amount = if (trimmed.length == 1) {
                TurnAmount.CW_90
            } else {
                when (trimmed[1]) {
                    '\'', '’', '′' -> TurnAmount.CCW_90
                    '2' -> TurnAmount.HALF_180
                    else -> throw IllegalArgumentException("Invalid move suffix in token: '$token'")
                }
            }
            return Move(face, amount)
        }

        /** Parses a whitespace-delimited sequence of Singmaster move tokens. */
        fun parseSequence(text: String): List<Move> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return emptyList()
            return trimmed.split(WHITESPACE).map { parse(it) }
        }

        private val WHITESPACE = Regex("\\s+")
    }
}
