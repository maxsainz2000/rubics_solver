package com.offlinecube.solver.core.cube

/** Result of running the 4-stage [CubeValidator] pipeline on a [FaceletCube]. */
sealed interface ValidationResult {
    data class Valid(val cubieCube: CubieCube) : ValidationResult
    data class Invalid(val issues: List<ValidationIssue>) : ValidationResult
}

/** Diagnostic issue emitted by [CubeValidator], carrying exact facelet indices to highlight. */
sealed class ValidationIssue(
    open val title: String,
    open val fixHint: String,
    open val highlightedFacelets: Set<Int>,
) {
    data class MissingStickers(val indices: Set<Int>) : ValidationIssue(
        title = "${indices.size} unpainted sticker(s)",
        fixHint = "Tap the pulsing empty stickers on the cube to assign their colors.",
        highlightedFacelets = indices,
    )

    data class WrongColorCount(
        val face: FaceId,
        val actual: Int,
        val indices: Set<Int>,
    ) : ValidationIssue(
        title = "${face.notation} color appears $actual/9 times",
        fixHint = if (actual > 9) {
            "Replace ${actual - 9} extra sticker(s) of this color."
        } else {
            "Paint ${9 - actual} more sticker(s) with this color."
        },
        highlightedFacelets = indices,
    )

    data class DuplicateCenters(val indices: Set<Int>) : ValidationIssue(
        title = "Duplicate center colors",
        fixHint = "Each of the 6 center stickers must be a distinct color.",
        highlightedFacelets = indices,
    )

    data class ImpossiblePiece(
        val pieceLabel: String,
        val indices: Set<Int>,
        override val fixHint: String,
    ) : ValidationIssue(
        title = "Impossible $pieceLabel piece",
        fixHint = fixHint,
        highlightedFacelets = indices,
    )

    data class DuplicatePiece(
        val pieceLabel: String,
        val indices: Set<Int>,
    ) : ValidationIssue(
        title = "Duplicate $pieceLabel piece",
        fixHint = "Two pieces share the same color combination. Recheck the highlighted stickers.",
        highlightedFacelets = indices,
    )

    data class EdgeFlipParity(val edgeIndices: Set<Int>) : ValidationIssue(
        title = "One flipped edge detected",
        fixHint = "A single edge cannot be flipped on a legal cube. Double-check the two stickers of one edge (if reassembled, physically flip one edge).",
        highlightedFacelets = edgeIndices,
    )

    data class CornerTwistParity(
        val cornerIndices: Set<Int>,
        val twistSumMod3: Int,
    ) : ValidationIssue(
        title = "Twisted corner detected",
        fixHint = "Corner twists don't sum evenly. Recheck a corner's sticker colors — or if the cube popped, gently twist one corner to match.",
        highlightedFacelets = cornerIndices,
    )

    data class PermutationParity(val affectedIndices: Set<Int>) : ValidationIssue(
        title = "Two pieces appear swapped",
        fixHint = "The cube has odd permutation parity. Recheck two adjacent edges or corners of similar colors.",
        highlightedFacelets = affectedIndices,
    )
}

/**
 * 4-stage structural and group-theoretic solvability validator for [FaceletCube].
 *
 * Supports arbitrary distinct-center orientations (not just canonical solved centers) by
 * remapping colors through the 6 center identities before verifying piece legality and parity.
 */
object CubeValidator {
    private val ALL_CORNER_FACELETS: Set<Int> =
        CubieCube.CORNER_FACELET.flatMapTo(LinkedHashSet()) { it.asIterable() }

    private val ALL_EDGE_FACELETS: Set<Int> =
        CubieCube.EDGE_FACELET.flatMapTo(LinkedHashSet()) { it.asIterable() }

    private val ALL_MOVABLE_FACELETS: Set<Int> =
        LinkedHashSet<Int>(48).apply {
            addAll(ALL_CORNER_FACELETS)
            addAll(ALL_EDGE_FACELETS)
        }

    fun validate(cube: FaceletCube): ValidationResult {
        // Stage 1 — Completeness & Swatch Counts
        val missing = LinkedHashSet<Int>()
        val indicesByColor = Array(6) { LinkedHashSet<Int>() }
        for (idx in 0 until 54) {
            val sticker = cube[idx]
            if (sticker == null) {
                missing.add(idx)
            } else {
                indicesByColor[sticker.index].add(idx)
            }
        }

        val stage1Issues = mutableListOf<ValidationIssue>()
        if (missing.isNotEmpty()) {
            stage1Issues.add(ValidationIssue.MissingStickers(missing))
        }
        for (face in FaceId.entries) {
            val indices = indicesByColor[face.index]
            val actual = indices.size
            // Always flag over-painted colors; flag under-painted colors once cube is complete.
            if (actual > 9 || (missing.isEmpty() && actual < 9)) {
                stage1Issues.add(
                    ValidationIssue.WrongColorCount(
                        face = face,
                        actual = actual,
                        indices = indices,
                    ),
                )
            }
        }
        if (stage1Issues.isNotEmpty()) {
            return ValidationResult.Invalid(stage1Issues)
        }

        // Stage 2 — Distinct Centers
        val centerIndicesByColor = LinkedHashMap<FaceId, MutableList<Int>>()
        for (face in FaceId.entries) {
            val centerIdx = face.centerFaceletIndex
            val color = cube[centerIdx]!!
            centerIndicesByColor.getOrPut(color) { mutableListOf() }.add(centerIdx)
        }
        val duplicateCenterIndices = centerIndicesByColor.values
            .filter { it.size > 1 }
            .flatten()
            .toCollection(LinkedHashSet())
        if (duplicateCenterIndices.isNotEmpty()) {
            return ValidationResult.Invalid(
                listOf(ValidationIssue.DuplicateCenters(duplicateCenterIndices)),
            )
        }

        // Build color -> physical face map so arbitrary distinct-center orientations work cleanly.
        val colorToCanonicalFace = Array(6) { FaceId.U }
        for (face in FaceId.entries) {
            val centerColor = cube[face.centerFaceletIndex]!!
            colorToCanonicalFace[centerColor.index] = face
        }
        val normalized = Array(54) { idx -> colorToCanonicalFace[cube[idx]!!.index] }

        // Stage 3 — Piece Legality (Corners & Edges)
        val stage3Issues = mutableListOf<ValidationIssue>()

        val cp = IntArray(8) { -1 }
        val co = IntArray(8)
        val seenCorners = IntArray(8) { -1 }

        for (slot in 0 until 8) {
            val faceletTriple = CubieCube.CORNER_FACELET[slot]
            val highlighted = faceletTriple.toCollection(LinkedHashSet())
            val s0 = normalized[faceletTriple[0]]
            val s1 = normalized[faceletTriple[1]]
            val s2 = normalized[faceletTriple[2]]
            val label = "corner ${CubieCube.CORNER_NAMES[slot]}"

            if (s0 == s1 || s1 == s2 || s0 == s2) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "A corner must have three distinct colors. Check the highlighted stickers.",
                    ),
                )
                continue
            }
            if (s0 == s1.opposite || s1 == s2.opposite || s0 == s2.opposite) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "A corner cannot contain opposite colors. Recheck the highlighted stickers.",
                    ),
                )
                continue
            }

            val colorSet = setOf(s0, s1, s2)
            val matchedPiece = (0 until 8).firstOrNull { pieceIdx ->
                val ref = CubieCube.CORNER_COLOR[pieceIdx]
                colorSet == setOf(ref[0], ref[1], ref[2])
            }
            if (matchedPiece == null) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "These three colors do not form a valid corner piece.",
                    ),
                )
                continue
            }

            val ref = CubieCube.CORNER_COLOR[matchedPiece]
            val matchedOri = (0 until 3).firstOrNull { ori ->
                normalized[faceletTriple[ori]] == ref[0] &&
                    normalized[faceletTriple[(ori + 1) % 3]] == ref[1] &&
                    normalized[faceletTriple[(ori + 2) % 3]] == ref[2]
            }
            if (matchedOri == null) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "This corner's colors are in an impossible mirrored order. Swap two stickers on this corner.",
                    ),
                )
                continue
            }

            if (seenCorners[matchedPiece] != -1) {
                val prevFacelets = CubieCube.CORNER_FACELET[seenCorners[matchedPiece]]
                val both = LinkedHashSet<Int>().apply {
                    addAll(prevFacelets.asIterable())
                    addAll(highlighted)
                }
                stage3Issues.add(
                    ValidationIssue.DuplicatePiece(
                        pieceLabel = "corner ${CubieCube.CORNER_NAMES[matchedPiece]}",
                        indices = both,
                    ),
                )
            } else {
                seenCorners[matchedPiece] = slot
            }
            cp[slot] = matchedPiece
            co[slot] = matchedOri
        }

        val ep = IntArray(12) { -1 }
        val eo = IntArray(12)
        val seenEdges = IntArray(12) { -1 }

        for (slot in 0 until 12) {
            val faceletPair = CubieCube.EDGE_FACELET[slot]
            val highlighted = faceletPair.toCollection(LinkedHashSet())
            val s0 = normalized[faceletPair[0]]
            val s1 = normalized[faceletPair[1]]
            val label = "edge ${CubieCube.EDGE_NAMES[slot]}"

            if (s0 == s1) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "An edge cannot have two identical colors. Check the highlighted stickers.",
                    ),
                )
                continue
            }
            if (s0 == s1.opposite) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "An edge cannot contain opposite colors. Recheck the highlighted stickers.",
                    ),
                )
                continue
            }

            var matchedPiece = -1
            var matchedFlip = 0
            for (pieceIdx in 0 until 12) {
                val ref = CubieCube.EDGE_COLOR[pieceIdx]
                if (s0 == ref[0] && s1 == ref[1]) {
                    matchedPiece = pieceIdx
                    matchedFlip = 0
                    break
                }
                if (s0 == ref[1] && s1 == ref[0]) {
                    matchedPiece = pieceIdx
                    matchedFlip = 1
                    break
                }
            }
            if (matchedPiece == -1) {
                stage3Issues.add(
                    ValidationIssue.ImpossiblePiece(
                        pieceLabel = label,
                        indices = highlighted,
                        fixHint = "These two colors do not form a valid edge piece.",
                    ),
                )
                continue
            }

            if (seenEdges[matchedPiece] != -1) {
                val prevFacelets = CubieCube.EDGE_FACELET[seenEdges[matchedPiece]]
                val both = LinkedHashSet<Int>().apply {
                    addAll(prevFacelets.asIterable())
                    addAll(highlighted)
                }
                stage3Issues.add(
                    ValidationIssue.DuplicatePiece(
                        pieceLabel = "edge ${CubieCube.EDGE_NAMES[matchedPiece]}",
                        indices = both,
                    ),
                )
            } else {
                seenEdges[matchedPiece] = slot
            }
            ep[slot] = matchedPiece
            eo[slot] = matchedFlip
        }

        if (stage3Issues.isNotEmpty()) {
            return ValidationResult.Invalid(stage3Issues)
        }

        // Stage 4 — Fundamental Solvability Theorem (Parity Invariants)
        val stage4Issues = mutableListOf<ValidationIssue>()

        val edgeFlipSum = eo.sum() and 1
        if (edgeFlipSum != 0) {
            stage4Issues.add(ValidationIssue.EdgeFlipParity(ALL_EDGE_FACELETS))
        }

        val cornerTwistSum = co.sum() % 3
        if (cornerTwistSum != 0) {
            stage4Issues.add(ValidationIssue.CornerTwistParity(ALL_CORNER_FACELETS, cornerTwistSum))
        }

        val cornerParity = inversionParity(cp)
        val edgeParity = inversionParity(ep)
        if (cornerParity != edgeParity) {
            stage4Issues.add(ValidationIssue.PermutationParity(ALL_MOVABLE_FACELETS))
        }

        if (stage4Issues.isNotEmpty()) {
            return ValidationResult.Invalid(stage4Issues)
        }

        return ValidationResult.Valid(CubieCube(cp, co, ep, eo))
    }

    private fun inversionParity(perm: IntArray): Int {
        var inversions = 0
        for (i in perm.indices) {
            for (j in i + 1 until perm.size) {
                if (perm[i] > perm[j]) inversions++
            }
        }
        return inversions and 1
    }
}
