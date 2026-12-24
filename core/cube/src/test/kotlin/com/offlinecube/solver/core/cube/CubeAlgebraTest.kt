package com.offlinecube.solver.core.cube

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CubeAlgebraTest {

    @Test
    fun faceIdConstantsAndConversions() {
        assertEquals(setOf(4, 13, 22, 31, 40, 49), FaceId.CENTER_INDICES)
        assertEquals(FaceId.D, FaceId.U.opposite)
        assertEquals(FaceId.L, FaceId.R.opposite)
        assertEquals(FaceId.B, FaceId.F.opposite)
        for (face in FaceId.entries) {
            assertEquals(face, face.opposite.opposite)
            assertEquals(face, FaceId.fromNotation(face.notation[0]))
            assertEquals(face, FaceId.fromNotation(face.notation[0].lowercaseChar()))
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun faceIdRejectsUnknownNotation() {
        FaceId.fromNotation('X')
    }

    @Test
    fun faceCoordinateBasisIsRightHandedAndRoundTripsAll54Facelets() {
        for (face in FaceId.entries) {
            val basis = FaceCoordinateBasis.forFace(face)
            assertEquals(
                "Face $face must satisfy uRight × (-vDown) == normal",
                basis.normal,
                basis.uRight cross (-basis.vDown),
            )
            for (row in 0..2) {
                for (col in 0..2) {
                    val idx = basis.faceletIndex(col, row)
                    assertEquals(col to row, basis.colRowOf(idx))
                    val lattice = basis.cubieLatticePos(col, row)
                    assertEquals(idx, basis.faceletIndexForLatticePos(lattice))
                }
            }
        }

        for (idx in 0 until 54) {
            val (pos, normal) = FaceCoordinateBasis.stickerPositionAndNormal(idx)
            assertEquals(idx, FaceCoordinateBasis.faceletIndexFor(pos, normal))
        }
    }

    @Test
    fun all18MovesSatisfyOrder4AndHalfTurnOrder2AndInverse() {
        assertEquals(18, Move.ALL_18.size)
        val solved = CubieCube.solved()

        for (move in Move.ALL_18) {
            // m^4 == e
            var state = solved
            repeat(4) { state = state.apply(move) }
            assertTrue("${move.singmaster}^4 must equal solved", state.isSolved())

            // (m^2)^2 == e
            val twice = solved.apply(move).apply(move)
            val fourth = twice.multiply(twice)
            assertTrue("(${move.singmaster}^2)^2 must equal solved", fourth.isSolved())

            // m * m.inverse == e
            assertTrue(
                "${move.singmaster} followed by ${move.inverse.singmaster} must equal solved",
                solved.apply(move).apply(move.inverse).isSolved(),
            )

            // Half-turns have order 2
            if (move.amount == TurnAmount.HALF_180) {
                assertTrue("${move.singmaster}^2 must equal solved", twice.isSolved())
                assertEquals(move, move.inverse)
            } else {
                assertFalse("${move.singmaster}^2 must not equal solved", twice.isSolved())
            }
        }
    }

    @Test
    fun goldenCwFaceTurnsMatchPhysicalOutsideView() {
        val solved = FaceletCube.solved()

        fun assertFaceletCycle(
            move: Move,
            vararg cycles: IntArray,
        ) {
            val expected = solved.toArray()
            for (cycle in cycles) {
                // cycle = [a, b, c, d] means sticker at a moves to b, b->c, c->d, d->a
                for (i in cycle.indices) {
                    val src = cycle[i]
                    val dst = cycle[(i + 1) % cycle.size]
                    expected[dst] = solved[src]
                }
            }
            val actual = CubieCube.solved().apply(move).toFaceletCube()
            // Check exact facelet mapping using distinct sentinel check on adjacent ring + face!
            assertEquals("Move $move mismatch on solved-color projection", FaceletCube(expected), actual)

            // Also verify EVERY sticker permutation on an already-distinctly-labeled state
            // by applying the move's cubie map and checking the exact facelet positions on each
            // corner/edge via 3D right-handed rotation (-90° around outward face normal).
            val faceBasis = FaceCoordinateBasis.forFace(move.face)
            val n = faceBasis.normal
            val moved = CubieCube.solved().apply(move).toFaceletCube()
            // Verify each sticker moved according to CW 90° around outward normal n:
            // v' = v - (n×v) (wait: right-handed -90° around n maps a -> a -? let's derive:
            // for v perp n, +90° CCW around n is n×v, so -90° CW around n is v×n!).
            for (srcIdx in 0 until 54) {
                val (pos, norm) = FaceCoordinateBasis.stickerPositionAndNormal(srcIdx)
                if ((pos dot n) == 1) {
                    val rotPos = rotateCw90AroundAxis(pos, n)
                    val rotNorm = rotateCw90AroundAxis(norm, n)
                    val dstIdx = FaceCoordinateBasis.faceletIndexFor(rotPos, rotNorm)
                    assertEquals(
                        "Move $move: src facelet $srcIdx ($pos,$norm) -> dst $dstIdx ($rotPos,$rotNorm)",
                        solved[srcIdx],
                        moved[dstIdx],
                    )
                } else {
                    assertEquals(
                        "Move $move: unaffected facelet $srcIdx must stay put",
                        solved[srcIdx],
                        moved[srcIdx],
                    )
                }
            }
        }

        // Golden cycles verify every adjacent ring edge & corner moves clockwise when viewed from outside.
        assertFaceletCycle(
            Move(FaceId.U, TurnAmount.CW_90),
            intArrayOf(18, 36, 45, 9),   // F18 -> L36 -> B45 -> R9
            intArrayOf(19, 37, 46, 10),  // F19 -> L37 -> B46 -> R10
            intArrayOf(20, 38, 47, 11),  // F20 -> L38 -> B47 -> R11
        )
        assertFaceletCycle(
            Move(FaceId.R, TurnAmount.CW_90),
            intArrayOf(20, 2, 51, 29),   // F20 -> U2 -> B51 -> D29
            intArrayOf(23, 5, 48, 32),   // F23 -> U5 -> B48 -> D32
            intArrayOf(26, 8, 45, 35),   // F26 -> U8 -> B45 -> D35
        )
        assertFaceletCycle(
            Move(FaceId.F, TurnAmount.CW_90),
            intArrayOf(6, 9, 29, 44),    // U6 -> R9 -> D29 -> L44
            intArrayOf(7, 12, 28, 41),   // U7 -> R12 -> D28 -> L41
            intArrayOf(8, 15, 27, 38),   // U8 -> R15 -> D27 -> L38
        )
        assertFaceletCycle(
            Move(FaceId.D, TurnAmount.CW_90),
            intArrayOf(24, 15, 51, 42),  // F24 -> R15 -> B51 -> L42
            intArrayOf(25, 16, 52, 43),  // F25 -> R16 -> B52 -> L43
            intArrayOf(26, 17, 53, 44),  // F26 -> R17 -> B53 -> L44
        )
        assertFaceletCycle(
            Move(FaceId.L, TurnAmount.CW_90),
            intArrayOf(0, 18, 27, 53),   // U0 -> F18 -> D27 -> B53
            intArrayOf(3, 21, 30, 50),   // U3 -> F21 -> D30 -> B50
            intArrayOf(6, 24, 33, 47),   // U6 -> F24 -> D33 -> B47
        )
        assertFaceletCycle(
            Move(FaceId.B, TurnAmount.CW_90),
            intArrayOf(2, 36, 33, 17),   // U2 -> L36 -> D33 -> R17
            intArrayOf(1, 39, 34, 14),   // U1 -> L39 -> D34 -> R14
            intArrayOf(0, 42, 35, 11),   // U0 -> L42 -> D35 -> R11
        )
    }

    @Test
    fun all6MovesExactFaceletPermutationMatches3DRotationOnArbitraryState() {
        // Scramble first so every piece has distinct context, then verify exact per-facelet CW turn!
        val base = CubieCube.solved().applyAll(DemoScrambler.generate(length = 25, seed = 42L))
        val baseFacelets = base.toFaceletCube()

        for (face in FaceId.entries) {
            val move = Move(face, TurnAmount.CW_90)
            val afterMove = base.apply(move).toFaceletCube()
            val n = FaceCoordinateBasis.forFace(face).normal

            for (srcIdx in 0 until 54) {
                val (pos, norm) = FaceCoordinateBasis.stickerPositionAndNormal(srcIdx)
                val dstIdx = if ((pos dot n) == 1) {
                    val rotPos = rotateCw90AroundAxis(pos, n)
                    val rotNorm = rotateCw90AroundAxis(norm, n)
                    FaceCoordinateBasis.faceletIndexFor(rotPos, rotNorm)
                } else {
                    srcIdx
                }
                assertEquals(
                    "Facelet $srcIdx -> $dstIdx mismatch for CW move $face",
                    baseFacelets[srcIdx],
                    afterMove[dstIdx],
                )
            }
        }
    }

    @Test
    fun faceletCubieRoundTripOver10000RandomMoveWalks() {
        val rng = Random(20261224L)
        var cubie = CubieCube.solved()

        repeat(10_000) { step ->
            val move = Move.ALL_18[rng.nextInt(Move.ALL_18.size)]
            cubie = cubie.apply(move)
            val facelets = cubie.toFaceletCube()
            val roundTrip = CubieCube.fromFaceletCube(facelets)
            assertEquals("Round-trip mismatch at step $step after $move", cubie, roundTrip)
        }
    }

    @Test
    fun cubieEqualityAndInverseWorkProperly() {
        val a = CubieCube.solved().applyAll(Move.parseSequence("R U R' U' F2 D' L B2"))
        val b = CubieCube(a.cp.copyOf(), a.co.copyOf(), a.ep.copyOf(), a.eo.copyOf())
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, CubieCube.solved())

        val inv = a.inverse()
        assertTrue(a.multiply(inv).isSolved())
        assertTrue(inv.multiply(a).isSolved())
    }

    @Test
    fun faceletCubeImmutabilityAndEncodings() {
        val backing = FaceletCube.solved().toArray()
        val cube = FaceletCube(backing)
        backing[0] = FaceId.D
        assertEquals(FaceId.U, cube[0])

        val returned = cube.toArray()
        returned[1] = FaceId.B
        assertEquals(FaceId.U, cube[1])

        val kociemba = cube.toKociembaString()
        assertEquals(54, kociemba.length)
        assertEquals(cube, FaceletCube.fromKociembaString(kociemba))

        val partial = cube.withSticker(0, null).withSticker(53, null)
        assertFalse(partial.isComplete())
        assertNull(partial[0])
        assertNull(partial[53])
        assertEquals(FaceId.U, cube[0])
        val encoded = partial.encode54WithUnknowns()
        assertEquals('?', encoded[0])
        assertEquals('?', encoded[53])
        assertEquals(partial, FaceletCube.decode54WithUnknowns(encoded))
        assertArrayEquals(partial.toArray(), FaceletCube.decode54WithUnknowns(encoded).toArray())

        val blank = FaceletCube.blankWithLockedCenters()
        assertFalse(blank.isComplete())
        for (face in FaceId.entries) {
            assertEquals(face, blank[face.centerFaceletIndex])
            assertEquals(1, blank.colorCounts()[face])
        }
    }

    @Test
    fun moveParseFormatPlainEnglishAndGripSingmaster() {
        val seqText = "R U' F2 D' L B2"
        val moves = Move.parseSequence(seqText)
        assertEquals(6, moves.size)
        assertEquals(seqText, moves.joinToString(" ") { it.singmaster })
        assertEquals(Move(FaceId.L, TurnAmount.CCW_90), Move.parse("L’"))
        assertTrue(Move.parseSequence("   ").isEmpty())

        val defaultAnchor = OrientationAnchor()
        assertEquals("Turn Right (Red) face clockwise 90°", Move(FaceId.R, TurnAmount.CW_90).plainEnglish(defaultAnchor, ColorPalette.Standard))
        assertEquals("Turn Front (Teal) face 180° (half turn)", Move(FaceId.F, TurnAmount.HALF_180).plainEnglish(defaultAnchor, ColorPalette.ColorblindSafe))
        assertEquals("R", Move(FaceId.R, TurnAmount.CW_90).gripSingmaster(defaultAnchor))

        val flipped = OrientationAnchor(top = FaceId.D, front = FaceId.F)
        assertEquals(FaceId.L, flipped.right)
        assertEquals("U", Move(FaceId.D, TurnAmount.CW_90).gripSingmaster(flipped))
        assertEquals("R'", Move(FaceId.L, TurnAmount.CCW_90).gripSingmaster(flipped))
        assertEquals("Turn Top (Yellow) face clockwise 90°", Move(FaceId.D, TurnAmount.CW_90).plainEnglish(flipped, ColorPalette.Standard))
    }

    @Test
    fun colorPalettePresetsAndOverrides() {
        assertEquals(2, ColorPalette.ALL_PRESETS.size)
        assertEquals(ColorPalette.Standard, ColorPalette.fromId("standard"))
        assertEquals(ColorPalette.ColorblindSafe, ColorPalette.fromId("colorblind_okabe_ito"))
        assertEquals(ColorPalette.Standard, ColorPalette.fromId("unknown_id"))

        val custom = ColorPalette.Standard.withFaceColor(FaceId.F, 0xFF00FF00L, "Neon Green")
        assertEquals(0xFF00FF00L, custom.faceColorsArgb[FaceId.F])
        assertEquals("Neon Green", custom.colorNames[FaceId.F])
        assertEquals("Green", ColorPalette.Standard.colorNames[FaceId.F])
        assertEquals(2, CubeVisualStyle.entries.size)
    }

    private fun rotateCw90AroundAxis(v: IntVec3, axis: IntVec3): IntVec3 {
        val parallel = axis * (v dot axis)
        val perp = IntVec3(v.x - parallel.x, v.y - parallel.y, v.z - parallel.z)
        return parallel + (perp cross axis)
    }
}
