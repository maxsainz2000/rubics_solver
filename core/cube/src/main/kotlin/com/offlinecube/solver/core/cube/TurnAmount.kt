package com.offlinecube.solver.core.cube

/** Quarter-turn amount for a face rotation looking directly at the face from outside. */
enum class TurnAmount(
    val quarterTurnsCw: Int,
    val suffix: String,
    val degreesLabel: String,
    val plainAction: String,
) {
    CW_90(1, "", "90°", "clockwise 90°"),
    CCW_90(-1, "'", "90°", "counter-clockwise 90°"),
    HALF_180(2, "2", "180°", "180° (half turn)"),
}
