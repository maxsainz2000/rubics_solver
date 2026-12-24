package com.offlinecube.solver.core.gl

import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceCoordinateBasis
import com.offlinecube.solver.core.cube.FaceId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class ProceduralCubeMeshTest {
    private fun assertValidMesh(name: String, mesh: MeshData) {
        assertTrue("$name vertexCount must be > 0", mesh.vertexCount > 0)
        assertTrue("$name indexCount must be > 0", mesh.indexCount > 0)
        assertEquals("$name indices must be triangle triples", 0, mesh.indexCount % 3)

        var i = 0
        while (i < mesh.vertices.size) {
            val px = mesh.vertices[i]
            val py = mesh.vertices[i + 1]
            val pz = mesh.vertices[i + 2]
            val nx = mesh.vertices[i + 3]
            val ny = mesh.vertices[i + 4]
            val nz = mesh.vertices[i + 5]
            assertTrue("$name pos must be finite", px.isFinite() && py.isFinite() && pz.isFinite())
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("$name normal must be unit length", 1f, nLen, 1e-3f)
            i += mesh.floatsPerVertex
        }

        for (idx in mesh.indices) {
            assertTrue("$name index $idx out of bounds [0, ${mesh.vertexCount})", idx in 0 until mesh.vertexCount)
        }
    }

    @Test
    fun classicAndStickerlessBodiesAndPatchesAreValid() {
        for (style in CubeVisualStyle.entries) {
            val body = ProceduralCubeMesh.createCubieBody(style)
            val patch = ProceduralCubeMesh.createLocalStickerPatch(style)
            assertValidMesh("$style body", body)
            assertValidMesh("$style patch", patch)

            // Center vertex (index 0) must be displaced strictly outside the cubie half-size
            val patchZ = patch.vertices[2]
            val bodyHalf = when (style) {
                CubeVisualStyle.CLASSIC_STICKERED -> ProceduralCubeMesh.CLASSIC_HALF_SIZE
                CubeVisualStyle.STICKERLESS -> ProceduralCubeMesh.STICKERLESS_HALF_SIZE
            }
            assertTrue("$style sticker must sit outside body ($patchZ > $bodyHalf)", patchZ > bodyHalf)
            assertEquals(0.008f, patchZ - bodyHalf, 1e-4f)
        }
    }

    @Test
    fun classicAndStickerlessColorsAndStickerCountMatchBlueprint() {
        assertEquals(0xFF16181DL, ProceduralCubeMesh.bodyColorArgb(CubeVisualStyle.CLASSIC_STICKERED))
        assertEquals(0xFF0F1115L, ProceduralCubeMesh.bodyColorArgb(CubeVisualStyle.STICKERLESS))

        val localClassic = ProceduralCubeMesh.createLocalStickerPatch(CubeVisualStyle.CLASSIC_STICKERED)
        for (faceletIdx in 0 until 54) {
            val transformed = ProceduralCubeMesh.transformStickerToFacelet(localClassic, faceletIdx)
            assertValidMesh("facelet_$faceletIdx", transformed)

            val expectedFace = FaceId.entries[faceletIdx / 9]
            val expectedNormal = FaceCoordinateBasis.forFace(expectedFace).normal
            val nx = transformed.vertices[3]
            val ny = transformed.vertices[4]
            val nz = transformed.vertices[5]
            assertEquals(expectedNormal.x.toFloat(), nx, 1e-4f)
            assertEquals(expectedNormal.y.toFloat(), ny, 1e-4f)
            assertEquals(expectedNormal.z.toFloat(), nz, 1e-4f)

            // Center vertex must sit at 1.508 along the outward normal
            val cx = transformed.vertices[0]
            val cy = transformed.vertices[1]
            val cz = transformed.vertices[2]
            val projAlongNormal = cx * expectedNormal.x + cy * expectedNormal.y + cz * expectedNormal.z
            assertEquals(1.508f, projAlongNormal, 1e-3f)
        }
    }
}
