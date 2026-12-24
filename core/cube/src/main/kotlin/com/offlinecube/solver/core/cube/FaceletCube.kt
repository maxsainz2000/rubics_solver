package com.offlinecube.solver.core.cube

/**
 * Immutable 54-sticker representation ordered as `U(0..8), R(9..17), F(18..26), D(27..35),
 * L(36..44), B(45..53)`. A `null` entry represents an unpainted sticker.
 */
class FaceletCube private constructor(
    private val stickers: Array<FaceId?>,
    @Suppress("UNUSED_PARAMETER") trustedCopy: Boolean,
) {
    constructor(stickers: Array<FaceId?>) : this(stickers.copyOf(), trustedCopy = true)

    init {
        require(stickers.size == 54) { "Expected 54 facelets, got ${stickers.size}" }
    }

    operator fun get(index: Int): FaceId? = stickers[index]

    /** Returns a copy of this cube with sticker [index] set to [face]. */
    fun withSticker(index: Int, face: FaceId?): FaceletCube {
        require(index in 0..53) { "Facelet index must be in 0..53, got $index" }
        val next = stickers.copyOf()
        next[index] = face
        return FaceletCube(next, trustedCopy = true)
    }

    /** Returns the count of stickers assigned to each [FaceId]. */
    fun colorCounts(): Map<FaceId, Int> {
        val counts = IntArray(FaceId.entries.size)
        for (sticker in stickers) {
            if (sticker != null) counts[sticker.index]++
        }
        return FaceId.entries.associateWith { counts[it.index] }
    }

    /** Returns `true` iff all 54 stickers are painted (non-null). */
    fun isComplete(): Boolean = stickers.none { it == null }

    /** Encodes a complete 54-sticker cube into a Kociemba string (`U/R/F/D/L/B`). */
    fun toKociembaString(): String {
        require(isComplete()) { "Cube has unpainted stickers" }
        return buildString(54) {
            for (sticker in stickers) {
                append(sticker!!.notation)
            }
        }
    }

    /** Encodes all 54 stickers, using `?` for unpainted (`null`) slots. */
    fun encode54WithUnknowns(): String = buildString(54) {
        for (sticker in stickers) {
            append(sticker?.notation ?: '?')
        }
    }

    /** Returns a defensive copy of the underlying 54-element sticker array. */
    fun toArray(): Array<FaceId?> = stickers.copyOf()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is FaceletCube) return false
        return stickers.contentEquals(other.stickers)
    }

    override fun hashCode(): Int = stickers.contentHashCode()

    override fun toString(): String = "FaceletCube(${encode54WithUnknowns()})"

    companion object {
        /** Returns a solved 54-sticker cube with canonical center colors. */
        fun solved(): FaceletCube =
            FaceletCube(Array(54) { FaceId.entries[it / 9] }, trustedCopy = true)

        /** Returns a blank cube with only the 6 canonical center stickers painted. */
        fun blankWithLockedCenters(): FaceletCube = FaceletCube(
            Array(54) { idx ->
                if (idx in FaceId.CENTER_INDICES) FaceId.entries[idx / 9] else null
            },
            trustedCopy = true,
        )

        /** Parses a complete 54-character Kociemba string (`U/R/F/D/L/B`). */
        fun fromKociembaString(s: String): FaceletCube {
            require(s.length == 54) { "Expected 54 characters, got ${s.length}" }
            val arr = Array<FaceId?>(54) { idx -> FaceId.fromNotation(s[idx]) }
            return FaceletCube(arr, trustedCopy = true)
        }

        /** Decodes a 54-character string where `?` represents an unpainted (`null`) sticker. */
        fun decode54WithUnknowns(s: String): FaceletCube {
            require(s.length == 54) { "Expected 54 characters, got ${s.length}" }
            val arr = Array<FaceId?>(54) { idx ->
                val ch = s[idx]
                if (ch == '?') null else FaceId.fromNotation(ch)
            }
            return FaceletCube(arr, trustedCopy = true)
        }
    }
}
