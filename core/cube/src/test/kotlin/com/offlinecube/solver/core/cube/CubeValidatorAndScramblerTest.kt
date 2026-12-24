package com.offlinecube.solver.core.cube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CubeValidatorAndScramblerTest {

    @Test
    fun solvedAndScrambledCubesAreValid() {
        val solved = FaceletCube.solved()
        val result = CubeValidator.validate(solved)
        assertTrue(result is ValidationResult.Valid)
        assertEquals(CubieCube.solved(), (result as ValidationResult.Valid).cubieCube)

        val scrambled = CubieCube.solved().applyAll(DemoScrambler.generate(length = 25, seed = 123L))
        val scrambledResult = CubeValidator.validate(scrambled.toFaceletCube())
        assertTrue(scrambledResult is ValidationResult.Valid)
        assertEquals(scrambled, (scrambledResult as ValidationResult.Valid).cubieCube)
    }

    @Test
    fun validCubesWithAll24RotatedCenterOrientationsPassValidation() {
        val scrambled = CubieCube.solved().applyAll(DemoScrambler.generate(length = 20, seed = 55L))
        val solvedFacelets = FaceletCube.solved()
        val scrambledFacelets = scrambled.toFaceletCube()

        for (anchor in OrientationAnchor.ALL_24) {
            // Relabel every color using canonicalToPhysical while keeping piece positions fixed,
            // producing a cube physically held in the rotated orientation.
            val rotatedSolved = remapColors(solvedFacelets) { anchor.canonicalToPhysical(it) }
            val rotatedScrambled = remapColors(scrambledFacelets) { anchor.canonicalToPhysical(it) }

            val r1 = CubeValidator.validate(rotatedSolved)
            assertTrue("Rotated solved anchor=$anchor must be valid, got $r1", r1 is ValidationResult.Valid)
            assertTrue((r1 as ValidationResult.Valid).cubieCube.isSolved())

            val r2 = CubeValidator.validate(rotatedScrambled)
            assertTrue("Rotated scrambled anchor=$anchor must be valid, got $r2", r2 is ValidationResult.Valid)
            assertEquals(scrambled, (r2 as ValidationResult.Valid).cubieCube)
        }
    }

    @Test
    fun stage1ReportsMissingStickers() {
        val blank = FaceletCube.blankWithLockedCenters()
        val result = CubeValidator.validate(blank)
        assertTrue(result is ValidationResult.Invalid)
        val issues = (result as ValidationResult.Invalid).issues
        val missing = issues.filterIsInstance<ValidationIssue.MissingStickers>()
        assertEquals(1, missing.size)
        assertEquals(48, missing.single().indices.size)
        assertEquals(48, missing.single().highlightedFacelets.size)

        val oneMissing = FaceletCube.solved().withSticker(8, null)
        val oneMissingIssues = (CubeValidator.validate(oneMissing) as ValidationResult.Invalid).issues
        assertEquals(1, oneMissingIssues.size)
        assertTrue(oneMissingIssues.single() is ValidationIssue.MissingStickers)
        assertEquals(setOf(8), oneMissingIssues.single().highlightedFacelets)
    }

    @Test
    fun stage1ReportsWrongColorCountsGreaterAndLessThanNine() {
        val bad = FaceletCube.solved().withSticker(27, FaceId.U) // D->U => U=10, D=8
        val result = CubeValidator.validate(bad) as ValidationResult.Invalid
        val wrongCounts = result.issues.filterIsInstance<ValidationIssue.WrongColorCount>()
        assertEquals(2, wrongCounts.size)

        val uIssue = wrongCounts.first { it.face == FaceId.U }
        val dIssue = wrongCounts.first { it.face == FaceId.D }
        assertEquals(10, uIssue.actual)
        assertEquals(8, dIssue.actual)
        assertEquals(10, uIssue.highlightedFacelets.size)
        assertEquals(8, dIssue.highlightedFacelets.size)

        // Missing sticker + over-painted color should still flag the >9 count
        val both = FaceletCube.solved().withSticker(0, null).withSticker(27, FaceId.U).withSticker(28, FaceId.U)
        val bothIssues = (CubeValidator.validate(both) as ValidationResult.Invalid).issues
        assertTrue(bothIssues.any { it is ValidationIssue.MissingStickers })
        assertTrue(bothIssues.any { it is ValidationIssue.WrongColorCount && it.face == FaceId.U && it.actual == 10 })
    }

    @Test
    fun stage2ReportsDuplicateCenters() {
        // Keep 9/9 color counts by swapping U's center (4) with R's corner sticker (9) -> center(U)=R duplicates center(R)=R
        val bad = FaceletCube.solved()
            .withSticker(FaceId.U.centerFaceletIndex, FaceId.R)
            .withSticker(9, FaceId.U)
        val result = CubeValidator.validate(bad) as ValidationResult.Invalid
        assertEquals(1, result.issues.size)
        val dup = result.issues.single() as ValidationIssue.DuplicateCenters
        assertEquals(setOf(4, 13), dup.indices)
    }

    @Test
    fun stage3ReportsOppositeColorEdgeAndIdenticalColorEdge() {
        // Swap U7 (on UF) with D28 (on DF): UF=(D,F) ok; wait -> swap U7 (on UF) with F25 (on DF) => UF=(F,F), DF=(D,U)
        val bad = FaceletCube.solved()
            .withSticker(7, FaceId.F)
            .withSticker(25, FaceId.U)
        val result = CubeValidator.validate(bad) as ValidationResult.Invalid
        val impossible = result.issues.filterIsInstance<ValidationIssue.ImpossiblePiece>()
        assertEquals(2, impossible.size)
        assertTrue(impossible.any { it.pieceLabel == "edge UF" && it.indices == setOf(7, 19) })
        assertTrue(impossible.any { it.pieceLabel == "edge DF" && it.indices == setOf(28, 25) })
    }

    @Test
    fun stage3ReportsOppositeColorCornerAndInvalidCyclicWinding() {
        // Opposite color on corner: swap U8 (URF) with D29 (DFR) -> wait, both U/D -> swap U8 (URF) with F26 (DFR) => URF=(F,R,F) dup, DFR=(D,U,R) opposite
        val oppCorner = FaceletCube.solved()
            .withSticker(8, FaceId.F)
            .withSticker(26, FaceId.U)
        val oppIssues = (CubeValidator.validate(oppCorner) as ValidationResult.Invalid).issues
            .filterIsInstance<ValidationIssue.ImpossiblePiece>()
        assertTrue(oppIssues.any { it.pieceLabel == "corner URF" && it.indices == setOf(8, 9, 20) })
        assertTrue(oppIssues.any { it.pieceLabel == "corner DFR" && it.indices == setOf(29, 26, 15) })

        // Mirrored/anti-cyclic corner winding: swap R9 and F20 on URF, and swap F18 and L38 on UFL to keep 9/9?
        // Actually swapping R9 and F20 keeps counts 9/9 immediately!
        val mirroredCorner = FaceletCube.solved()
            .withSticker(9, FaceId.F)
            .withSticker(20, FaceId.R)
        val mirroredIssues = (CubeValidator.validate(mirroredCorner) as ValidationResult.Invalid).issues
            .filterIsInstance<ValidationIssue.ImpossiblePiece>()
        assertEquals(1, mirroredIssues.size)
        assertEquals("corner URF", mirroredIssues.single().pieceLabel)
        assertEquals(setOf(8, 9, 20), mirroredIssues.single().indices)
        assertTrue(mirroredIssues.single().fixHint.contains("mirrored"))
    }

    @Test
    fun stage3ReportsDuplicateEdgeAndDuplicateCorner() {
        // Duplicate edge while preserving 9/9 counts:
        // Replace UF (U,F) with UR (U,R), and replace DR (D,R) with DF (D,F)
        val dupEdge = FaceletCube.solved()
            .withSticker(19, FaceId.R) // UF becomes (U,R) == UR
            .withSticker(16, FaceId.F) // DR becomes (D,F) == DF
        val edgeIssues = (CubeValidator.validate(dupEdge) as ValidationResult.Invalid).issues
            .filterIsInstance<ValidationIssue.DuplicatePiece>()
        assertTrue(edgeIssues.any { it.pieceLabel == "edge UR" && it.indices == setOf(5, 10, 7, 19) })
        assertTrue(edgeIssues.any { it.pieceLabel == "edge DF" && it.indices == setOf(32, 16, 28, 25) })

        // Duplicate corner while preserving 9/9 counts:
        // {URF, DBL, UFL, DRB} = 2U,2D,2R,2L,2F,2B -> set UFL=URF and DRB=DBL
        val dupCorner = FaceletCube.solved()
            .withSticker(18, FaceId.R) // UFL [U6,F18,L38] -> [U,R,F] == URF
            .withSticker(38, FaceId.F)
            .withSticker(17, FaceId.B) // DRB [D35,R17,B51] -> [D,B,L] == DBL
            .withSticker(51, FaceId.L)
        val cornerIssues = (CubeValidator.validate(dupCorner) as ValidationResult.Invalid).issues
            .filterIsInstance<ValidationIssue.DuplicatePiece>()
        assertTrue(cornerIssues.any { it.pieceLabel == "corner URF" })
        assertTrue(cornerIssues.any { it.pieceLabel == "corner DBL" })
    }

    @Test
    fun stage4ReportsEdgeFlipCornerTwistAndPermutationParities() {
        val solved = CubieCube.solved()

        // 1. Single flipped edge
        val flippedEdge = solved.copy(eo = solved.eo.copyOf().also { it[0] = 1 }).toFaceletCube()
        val flipIssues = (CubeValidator.validate(flippedEdge) as ValidationResult.Invalid).issues
        assertEquals(1, flipIssues.size)
        assertTrue(flipIssues.single() is ValidationIssue.EdgeFlipParity)
        assertEquals(24, flipIssues.single().highlightedFacelets.size)

        // 2. Corner twist sum mod 3 == 1
        val twist1 = solved.copy(co = solved.co.copyOf().also { it[0] = 1 }).toFaceletCube()
        val twist1Issues = (CubeValidator.validate(twist1) as ValidationResult.Invalid).issues
        assertEquals(1, twist1Issues.size)
        val ct1 = twist1Issues.single() as ValidationIssue.CornerTwistParity
        assertEquals(1, ct1.twistSumMod3)
        assertEquals(24, ct1.highlightedFacelets.size)

        // 3. Corner twist sum mod 3 == 2
        val twist2 = solved.copy(co = solved.co.copyOf().also { it[0] = 2 }).toFaceletCube()
        val twist2Issues = (CubeValidator.validate(twist2) as ValidationResult.Invalid).issues
        assertEquals(1, twist2Issues.size)
        val ct2 = twist2Issues.single() as ValidationIssue.CornerTwistParity
        assertEquals(2, ct2.twistSumMod3)

        // 4. Odd permutation parity (swap two edges only)
        val swappedEdges = solved.copy(
            ep = solved.ep.copyOf().also { it[0] = 1; it[1] = 0 },
        ).toFaceletCube()
        val permEdgeIssues = (CubeValidator.validate(swappedEdges) as ValidationResult.Invalid).issues
        assertEquals(1, permEdgeIssues.size)
        assertTrue(permEdgeIssues.single() is ValidationIssue.PermutationParity)
        assertEquals(48, permEdgeIssues.single().highlightedFacelets.size)

        // 5. Odd permutation parity (swap two corners only)
        val swappedCorners = solved.copy(
            cp = solved.cp.copyOf().also { it[0] = 1; it[1] = 0 },
        ).toFaceletCube()
        val permCornerIssues = (CubeValidator.validate(swappedCorners) as ValidationResult.Invalid).issues
        assertEquals(1, permCornerIssues.size)
        assertTrue(permCornerIssues.single() is ValidationIssue.PermutationParity)

        // 6. All three parity errors reported together
        val allThree = solved.copy(
            eo = solved.eo.copyOf().also { it[0] = 1 },
            co = solved.co.copyOf().also { it[0] = 1 },
            ep = solved.ep.copyOf().also { it[0] = 1; it[1] = 0 },
        ).toFaceletCube()
        val allThreeIssues = (CubeValidator.validate(allThree) as ValidationResult.Invalid).issues
        assertEquals(3, allThreeIssues.size)
        assertTrue(allThreeIssues.any { it is ValidationIssue.EdgeFlipParity })
        assertTrue(allThreeIssues.any { it is ValidationIssue.CornerTwistParity })
        assertTrue(allThreeIssues.any { it is ValidationIssue.PermutationParity })
    }

    @Test
    fun demoScramblerIsDeterministicNonRedundantAndValid() {
        assertTrue(DemoScrambler.generate(length = 0, seed = 1L).isEmpty())
        assertEquals(1, DemoScrambler.generate(length = 1, seed = 1L).size)
        assertEquals(20, DemoScrambler.generate(seed = 1L).size)
        assertEquals(50, DemoScrambler.generate(length = 50, seed = 1L).size)

        val s1 = DemoScrambler.generate(length = 20, seed = 12345L)
        val s2 = DemoScrambler.generate(length = 20, seed = 12345L)
        val s3 = DemoScrambler.generate(length = 20, seed = 54321L)
        assertEquals(s1, s2)
        assertNotEquals(s1, s3)

        // Check non-redundancy across 200 long scrambles
        for (seed in 0L until 200L) {
            val scramble = DemoScrambler.generate(length = 30, seed = seed)
            assertEquals(30, scramble.size)
            for (i in 1 until scramble.size) {
                assertNotEquals(
                    "Consecutive same-face move at index $i (seed=$seed): $scramble",
                    scramble[i - 1].face,
                    scramble[i].face,
                )
            }
            for (i in 2 until scramble.size) {
                val redundant = scramble[i - 1].face == scramble[i - 2].face.opposite &&
                    scramble[i].face == scramble[i - 2].face
                assertTrue(
                    "Redundant opposite-face commutation at index $i (seed=$seed): $scramble",
                    !redundant,
                )
            }

            val facelets = CubieCube.solved().applyAll(scramble).toFaceletCube()
            assertTrue(
                "Scramble seed=$seed produced invalid cube",
                CubeValidator.validate(facelets) is ValidationResult.Valid,
            )
        }
    }

    private fun remapColors(cube: FaceletCube, map: (FaceId) -> FaceId): FaceletCube {
        val arr = Array<FaceId?>(54) { idx -> cube[idx]?.let(map) }
        return FaceletCube(arr)
    }
}
