package com.offlinecube.solver.core.cube

/**
 * Right-handed $S_4$ holding orientation anchor specifying which physical cube face is held
 * on top and in front.
 *
 * Coordinate convention (`+X = R`, `+Y = U`, `+Z = F`):
 * `right = top × front`, so for the default grip `(top = U, front = F)`,
 * `right = (0, 1, 0) × (0, 0, 1) = (1, 0, 0) = R` and `det([right, top, front]) = +1`.
 */
data class OrientationAnchor(
    val top: FaceId = FaceId.U,
    val front: FaceId = FaceId.F,
) {
    init {
        require(top != front && top != front.opposite) {
            "Top ($top) and Front ($front) must be orthogonal faces"
        }
    }

    /** Right face determined by the right-handed cross product `top × front`. */
    val right: FaceId get() = crossRightFace(top, front)

    /** Left face (`right.opposite`). */
    val left: FaceId get() = right.opposite

    /** Bottom face (`top.opposite`). */
    val bottom: FaceId get() = top.opposite

    /** Back face (`front.opposite`). */
    val back: FaceId get() = front.opposite

    private val canonicalToPhysicalMap: Array<FaceId> = Array(6) { idx ->
        when (FaceId.entries[idx]) {
            FaceId.U -> top
            FaceId.R -> right
            FaceId.F -> front
            FaceId.D -> bottom
            FaceId.L -> left
            FaceId.B -> back
        }
    }

    private val physicalToCanonicalMap: Array<FaceId> = Array(6) { FaceId.U }.also { arr ->
        for (cIdx in 0 until 6) {
            arr[canonicalToPhysicalMap[cIdx].index] = FaceId.entries[cIdx]
        }
    }

    private val canonicalFaceletToPhysical: IntArray by lazy {
        IntArray(54) { canonIdx ->
            val (canonPos, canonNormal) = FaceCoordinateBasis.stickerPositionAndNormal(canonIdx)
            val physPos = rotateCanonicalToPhysical(canonPos)
            val physNormal = rotateCanonicalToPhysical(canonNormal)
            FaceCoordinateBasis.faceletIndexFor(physPos, physNormal)
        }
    }

    private val physicalFaceletToCanonical: IntArray by lazy {
        IntArray(54).also { arr ->
            for (canonIdx in 0 until 54) {
                arr[canonicalFaceletToPhysical[canonIdx]] = canonIdx
            }
        }
    }

    /** Maps a canonical frame face (`U=top, F=front, R=right, ...`) to its physical face. */
    fun canonicalToPhysical(face: FaceId): FaceId = canonicalToPhysicalMap[face.index]

    /** Maps a physical face to its canonical grip role (`top->U, front->F, right->R, ...`). */
    fun physicalToCanonical(face: FaceId): FaceId = physicalToCanonicalMap[face.index]

    /**
     * Conjugates a physical [FaceletCube] into the canonical frame (`U=top, F=front, R=right`).
     * Unpainted (`null`) stickers are preserved in their rotated positions.
     */
    fun conjugateFaceletsToCanonical(facelets: FaceletCube): FaceletCube {
        val result = Array<FaceId?>(54) { canonIdx ->
            val physIdx = canonicalFaceletToPhysical[canonIdx]
            val color = facelets[physIdx]
            if (color == null) null else physicalToCanonical(color)
        }
        return FaceletCube(result)
    }

    /**
     * Conjugates a canonical [FaceletCube] back into the physical frame.
     */
    fun conjugateFaceletsFromCanonical(facelets: FaceletCube): FaceletCube {
        val result = Array<FaceId?>(54) { physIdx ->
            val canonIdx = physicalFaceletToCanonical[physIdx]
            val color = facelets[canonIdx]
            if (color == null) null else canonicalToPhysical(color)
        }
        return FaceletCube(result)
    }

    /** Conjugates a physical [CubieCube] into the canonical frame: `Q^{-1} * phys * Q`. */
    fun conjugateToCanonical(cubie: CubieCube): CubieCube =
        CubieCube.fromFaceletCube(conjugateFaceletsToCanonical(cubie.toFaceletCube()))

    /** Conjugates a canonical [CubieCube] back into the physical frame: `Q * canon * Q^{-1}`. */
    fun conjugateFromCanonical(cubie: CubieCube): CubieCube =
        CubieCube.fromFaceletCube(conjugateFaceletsFromCanonical(cubie.toFaceletCube()))

    /** Maps a physical [Move] into the canonical frame (`Q^{-1}`). */
    fun conjugateMoveToCanonical(move: Move): Move =
        Move(face = physicalToCanonical(move.face), amount = move.amount)

    /** Maps a canonical [Move] back into the physical frame (`Q`). */
    fun conjugateMoveToPhysical(move: Move): Move =
        Move(face = canonicalToPhysical(move.face), amount = move.amount)

    /**
     * Returns the column-major 4×4 proper rotation matrix (`det = +1`) mapping canonical basis
     * vectors `(R=+X, U=+Y, F=+Z)` to physical basis vectors `(right, top, front)`.
     */
    fun worldRotationMatrix4x4(): FloatArray {
        val rx = FaceCoordinateBasis.forFace(right).normal
        val uy = FaceCoordinateBasis.forFace(top).normal
        val fz = FaceCoordinateBasis.forFace(front).normal
        return floatArrayOf(
            // Column 0 (+X -> right)
            rx.x.toFloat(), rx.y.toFloat(), rx.z.toFloat(), 0f,
            // Column 1 (+Y -> top)
            uy.x.toFloat(), uy.y.toFloat(), uy.z.toFloat(), 0f,
            // Column 2 (+Z -> front)
            fz.x.toFloat(), fz.y.toFloat(), fz.z.toFloat(), 0f,
            // Column 3 (homogeneous)
            0f, 0f, 0f, 1f,
        )
    }

    private fun rotateCanonicalToPhysical(v: IntVec3): IntVec3 {
        val r = FaceCoordinateBasis.forFace(right).normal
        val u = FaceCoordinateBasis.forFace(top).normal
        val f = FaceCoordinateBasis.forFace(front).normal
        return r * v.x + u * v.y + f * v.z
    }

    companion object {
        /** Computes the right-hand face for `(top, front)` using `right = top × front`. */
        fun crossRightFace(top: FaceId, front: FaceId): FaceId {
            require(top != front && top != front.opposite) {
                "Top ($top) and Front ($front) must be orthogonal faces"
            }
            val uVec = FaceCoordinateBasis.forFace(top).normal
            val fVec = FaceCoordinateBasis.forFace(front).normal
            return IntVec3.toFaceId(uVec cross fVec)
        }

        /** All 24 valid orthogonal right-handed orientations in $S_4$. */
        val ALL_24: List<OrientationAnchor> = FaceId.entries.flatMap { top ->
            FaceId.entries
                .filter { front -> front != top && front != top.opposite }
                .map { front -> OrientationAnchor(top = top, front = front) }
        }
    }
}
