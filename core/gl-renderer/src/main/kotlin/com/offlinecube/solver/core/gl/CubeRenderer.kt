package com.offlinecube.solver.core.gl

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.os.SystemClock
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceCoordinateBasis
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.IntVec3
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.core.cube.TurnAmount
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max
import kotlin.math.tan

/** Immutable snapshot exposed lock-free to the UI thread for tap ray-picking. */
private class PickSnapshot(
    val viewProjMatrix: FloatArray,
    val anchor: OrientationAnchor,
    val viewportW: Int,
    val viewportH: Int,
)

/** Managed OpenGL ES 3.0 indexed vertex array handle bundle. */
private class GlMeshHandle {
    var vao: Int = 0
    var vbo: Int = 0
    var ebo: Int = 0
    var indexCount: Int = 0

    fun release() {
        if (vao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            vao = 0
        }
        if (vbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
            vbo = 0
        }
        if (ebo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(ebo), 0)
            ebo = 0
        }
        indexCount = 0
    }
}

/**
 * OpenGL ES 3.0 Rubik's cube renderer adhering strictly to `<= 6` draw calls per frame:
 * 1. Static cubie bodies
 * 2. Active rotating-slice cubie bodies
 * 3. Static stickers (`glPolygonOffset(-1f, -1f)`)
 * 4. Active rotating-slice stickers (`glPolygonOffset(-1f, -1f)`)
 * 5. Ground ambient contact shadow quad (`y = -2.05f`)
 * 6. Curved translucent 3D turn-arrow ribbon (`depthMask = false`)
 *
 * Rebuilds all shader programs, VAO/VBO/EBO handles cleanly on every [onSurfaceCreated]
 * to recover seamlessly from EGL context loss.
 */
class CubeRenderer : GLSurfaceView.Renderer {
    private val sceneStateRef = AtomicReference(CubeSceneState())
    private val pickSnapshotRef = AtomicReference<PickSnapshot?>(null)

    private val camera = CameraChoreographer()
    private val moveAnimator = MoveAnimator()

    @Volatile
    var lastGlError: Int = GLES30.GL_NO_ERROR
        private set

    var onContinuousRenderRequiredChanged: ((Boolean) -> Unit)? = null
    var onCameraViewChanged: ((String) -> Unit)? = null
    var onDoubleTurnBadgeProjected: ((ProjectedArrowBadge?) -> Unit)? = null

    private var viewportW: Int = 1
    private var viewportH: Int = 1
    private var lastFrameNanos: Long = 0L
    private var startTimeNanos: Long = 0L
    @Volatile
    private var isUserDragging: Boolean = false
    private val continuousRenderActive = java.util.concurrent.atomic.AtomicBoolean(false)

    private var lastCameraLabel: String? = null
    private var lastCameraEmitMs: Long = 0L
    private var lastBadgeEmitMs: Long = 0L
    private var lastEmittedBadgeVisible: Boolean = false
    private var lastEmittedBadgeText: String? = null

    // GL shader programs & uniform locations
    private var cubeProgram: Int = 0
    private var cubeMvpLoc: Int = -1
    private var cubeModelLoc: Int = -1
    private var cubeNormalMatrixLoc: Int = -1
    private var cubeCameraPosLoc: Int = -1
    private var cubeTimeLoc: Int = -1

    private var arrowProgram: Int = 0
    private var arrowMvpLoc: Int = -1
    private var arrowTimeLoc: Int = -1
    private var arrowColorLoc: Int = -1

    private var shadowProgram: Int = 0
    private var shadowMvpLoc: Int = -1
    private var shadowOpacityLoc: Int = -1

    // GL mesh handles (rebuilt cleanly on every onSurfaceCreated)
    private val staticBodyMesh = GlMeshHandle()
    private val activeBodyMesh = GlMeshHandle()
    private val staticStickerMesh = GlMeshHandle()
    private val activeStickerMesh = GlMeshHandle()
    private val shadowQuadMesh = GlMeshHandle()
    private val arrowSingleCwMesh = GlMeshHandle()
    private val arrowSingleCcwMesh = GlMeshHandle()
    private val arrowDoubleCwMesh = GlMeshHandle()

    // Cached procedural geometry per visual style
    private var cachedStyle: CubeVisualStyle? = null
    private var cachedCubieBody: MeshData? = null
    private var cachedFaceletMeshes: Array<MeshData>? = null

    // Batch rebuild cache key
    private var lastBatchState: CubeSceneState? = null
    private var lastBatchSliceFace: FaceId? = null
    private var batchDirty: Boolean = true

    // Reusable per-frame matrices (zero GC churn on GL thread)
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val anchorModelMatrix = FloatArray(16)
    private val sliceRotMatrix = FloatArray(16)
    private val activeModelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val normalMatrix = FloatArray(9)
    private val arrowFaceOrientMatrix = FloatArray(16)
    private val arrowModelMatrix = FloatArray(16)

    // --- Thread-safe external controls ---

    fun updateSceneState(state: CubeSceneState) {
        sceneStateRef.set(state)
        updateContinuousRenderFlag(state)
    }

    fun getCurrentSceneState(): CubeSceneState = sceneStateRef.get()

    /** Called on the GL thread via `queueEvent`. */
    fun enqueueMoveAnimation(
        move: Move,
        playbackSpeed: Float = 1f,
        onComplete: () -> Unit = {},
    ) {
        moveAnimator.startTurn(move, playbackSpeed, onComplete)
        batchDirty = true
        updateContinuousRenderFlag(sceneStateRef.get())
    }

    /** Called on the GL thread via `queueEvent`. */
    fun orbitToFace(face: FaceId) {
        camera.orbitToFace(face, sceneStateRef.get().anchor)
        updateContinuousRenderFlag(sceneStateRef.get())
    }

    /** Called on the GL thread via `queueEvent`. */
    fun orbitToFacelets(indices: Set<Int>) {
        camera.orbitToFacelets(indices, sceneStateRef.get().anchor)
        updateContinuousRenderFlag(sceneStateRef.get())
    }

    /** Called on the GL thread via `queueEvent`. */
    fun resetCamera() {
        camera.resetToHome()
        updateContinuousRenderFlag(sceneStateRef.get())
    }

    /** Called on the GL thread via `queueEvent`. */
    fun onUserDragDelta(deltaYawDeg: Float, deltaPitchDeg: Float) {
        camera.onUserDragDelta(deltaYawDeg, deltaPitchDeg)
        moveAnimator.suspendPreview()
        updateContinuousRenderFlag(sceneStateRef.get())
    }

    /** Called on the GL thread via `queueEvent`. */
    fun setUserDragging(dragging: Boolean) {
        if (isUserDragging != dragging) {
            isUserDragging = dragging
            if (dragging) {
                moveAnimator.suspendPreview()
            }
            updateContinuousRenderFlag(sceneStateRef.get())
        }
    }

    /** Lock-free UI-thread raycast using the most recently rendered camera projection. */
    fun pickStickerAt(xPx: Float, yPx: Float): RayPickResult? {
        val snap = pickSnapshotRef.get() ?: return null
        return CubeRayPicker.pick(
            xPx = xPx,
            yPx = yPx,
            viewportW = snap.viewportW,
            viewportH = snap.viewportH,
            viewProjMatrix = snap.viewProjMatrix,
            anchor = snap.anchor,
        )
    }

    fun checkGlError(): Int {
        var firstError = GLES30.GL_NO_ERROR
        while (true) {
            val err = GLES30.glGetError()
            if (err == GLES30.GL_NO_ERROR) break
            if (firstError == GLES30.GL_NO_ERROR) {
                firstError = err
            }
        }
        if (firstError != GLES30.GL_NO_ERROR) {
            lastGlError = firstError
        }
        return firstError
    }

    // --- GLSurfaceView.Renderer lifecycle ---

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // Clear stale handles if recovering from EGL context loss
        cubeProgram = 0
        arrowProgram = 0
        shadowProgram = 0
        staticBodyMesh.vao = 0; staticBodyMesh.vbo = 0; staticBodyMesh.ebo = 0; staticBodyMesh.indexCount = 0
        activeBodyMesh.vao = 0; activeBodyMesh.vbo = 0; activeBodyMesh.ebo = 0; activeBodyMesh.indexCount = 0
        staticStickerMesh.vao = 0; staticStickerMesh.vbo = 0; staticStickerMesh.ebo = 0; staticStickerMesh.indexCount = 0
        activeStickerMesh.vao = 0; activeStickerMesh.vbo = 0; activeStickerMesh.ebo = 0; activeStickerMesh.indexCount = 0
        shadowQuadMesh.vao = 0; shadowQuadMesh.vbo = 0; shadowQuadMesh.ebo = 0; shadowQuadMesh.indexCount = 0
        arrowSingleCwMesh.vao = 0; arrowSingleCwMesh.vbo = 0; arrowSingleCwMesh.ebo = 0; arrowSingleCwMesh.indexCount = 0
        arrowSingleCcwMesh.vao = 0; arrowSingleCcwMesh.vbo = 0; arrowSingleCcwMesh.ebo = 0; arrowSingleCcwMesh.indexCount = 0
        arrowDoubleCwMesh.vao = 0; arrowDoubleCwMesh.vbo = 0; arrowDoubleCwMesh.ebo = 0; arrowDoubleCwMesh.indexCount = 0
        lastGlError = GLES30.GL_NO_ERROR

        // Dark-first studio backdrop (#0E1117)
        GLES30.glClearColor(0.0549f, 0.0667f, 0.0902f, 1.0f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)

        compilePrograms()
        uploadStaticMeshes()

        batchDirty = true
        lastBatchState = null
        lastFrameNanos = SystemClock.elapsedRealtimeNanos()
        startTimeNanos = lastFrameNanos
        checkGlError()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = max(1, width)
        viewportH = max(1, height)
        GLES30.glViewport(0, 0, viewportW, viewportH)
        updateProjectionMatrix()
        checkGlError()
    }

    override fun onDrawFrame(gl: GL10?) {
        val nowNanos = SystemClock.elapsedRealtimeNanos()
        val rawDeltaMs = if (lastFrameNanos == 0L) 16L else (nowNanos - lastFrameNanos) / 1_000_000L
        val deltaMs = rawDeltaMs.coerceIn(0L, 64L)
        lastFrameNanos = nowNanos
        val elapsedSec = ((nowNanos - startTimeNanos) / 1_000_000_000.0).toFloat()

        val state = sceneStateRef.get()

        // 1. Advance camera & move animations
        val orbiting = camera.advance(deltaMs)
        val activeSlice = moveAnimator.advance(
            deltaMs = deltaMs,
            previewMove = state.activeMove,
            previewEnabled = state.enableMotionPreview,
            isUserDragging = isUserDragging,
        )

        val effectiveDist = effectiveCameraDistance()
        val cameraPos = camera.cameraPosition(effectiveDist)
        camera.viewMatrix(viewMatrix, effectiveDist)
        Mat4.multiply(projMatrix, viewMatrix, viewProjMatrix)
        CubeCoordinateMapping.anchorModelToWorldMatrix(state.anchor, anchorModelMatrix)

        // Publish latest ray-pick snapshot lock-free
        pickSnapshotRef.set(
            PickSnapshot(
                viewProjMatrix = viewProjMatrix.copyOf(),
                anchor = state.anchor,
                viewportW = viewportW,
                viewportH = viewportH,
            ),
        )

        // 2. Rebuild batched buffers only when state or active slice face changed
        val sliceFace = activeSlice?.move?.face
        if (batchDirty || state !== lastBatchState || sliceFace != lastBatchSliceFace) {
            rebuildCubeBatches(state, sliceFace)
            lastBatchState = state
            lastBatchSliceFace = sliceFace
            batchDirty = false
        }

        // 3. Clear frame
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        // 4. Opaque passes (Draw calls 1–4)
        GLES30.glUseProgram(cubeProgram)
        GLES30.glUniform3f(cubeCameraPosLoc, cameraPos.x, cameraPos.y, cameraPos.z)
        GLES30.glUniform1f(cubeTimeLoc, elapsedSec)

        // Static group matrices
        Mat4.multiply(viewProjMatrix, anchorModelMatrix, mvpMatrix)
        Mat4.toUpper3x3(anchorModelMatrix, normalMatrix)
        GLES30.glUniformMatrix4fv(cubeMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(cubeModelLoc, 1, false, anchorModelMatrix, 0)
        GLES30.glUniformMatrix3fv(cubeNormalMatrixLoc, 1, false, normalMatrix, 0)

        // Draw 1: Static cubie bodies
        drawMesh(staticBodyMesh)

        // Draw 2: Active rotating-slice cubie bodies
        val hasActiveSlice = activeSlice != null && activeBodyMesh.indexCount > 0
        if (hasActiveSlice) {
            CubeCoordinateMapping.sliceRotationMatrix(activeSlice.move.face, activeSlice.angleDeg, sliceRotMatrix)
            Mat4.multiply(anchorModelMatrix, sliceRotMatrix, activeModelMatrix)
            Mat4.multiply(viewProjMatrix, activeModelMatrix, mvpMatrix)
            Mat4.toUpper3x3(activeModelMatrix, normalMatrix)
            GLES30.glUniformMatrix4fv(cubeMvpLoc, 1, false, mvpMatrix, 0)
            GLES30.glUniformMatrix4fv(cubeModelLoc, 1, false, activeModelMatrix, 0)
            GLES30.glUniformMatrix3fv(cubeNormalMatrixLoc, 1, false, normalMatrix, 0)
            drawMesh(activeBodyMesh)
        }

        // Stickers use polygon offset to eliminate Z-fighting at grazing angles
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(-1f, -1f)

        // Draw 3: Static stickers
        Mat4.multiply(viewProjMatrix, anchorModelMatrix, mvpMatrix)
        Mat4.toUpper3x3(anchorModelMatrix, normalMatrix)
        GLES30.glUniformMatrix4fv(cubeMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(cubeModelLoc, 1, false, anchorModelMatrix, 0)
        GLES30.glUniformMatrix3fv(cubeNormalMatrixLoc, 1, false, normalMatrix, 0)
        drawMesh(staticStickerMesh)

        // Draw 4: Active rotating-slice stickers
        if (hasActiveSlice && activeStickerMesh.indexCount > 0) {
            Mat4.multiply(viewProjMatrix, activeModelMatrix, mvpMatrix)
            Mat4.toUpper3x3(activeModelMatrix, normalMatrix)
            GLES30.glUniformMatrix4fv(cubeMvpLoc, 1, false, mvpMatrix, 0)
            GLES30.glUniformMatrix4fv(cubeModelLoc, 1, false, activeModelMatrix, 0)
            GLES30.glUniformMatrix3fv(cubeNormalMatrixLoc, 1, false, normalMatrix, 0)
            drawMesh(activeStickerMesh)
        }

        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)

        // 5. Translucent passes (Draw calls 5–6)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)

        // Draw 5: Ground contact shadow quad at y = -2.05f
        GLES30.glUseProgram(shadowProgram)
        GLES30.glUniformMatrix4fv(shadowMvpLoc, 1, false, viewProjMatrix, 0)
        GLES30.glUniform1f(shadowOpacityLoc, 0.44f)
        drawMesh(shadowQuadMesh)

        // Draw 6: 3D curved translucent turn arrow ribbon
        val arrowMove = state.activeMove ?: moveAnimator.currentTurnMove
        if (arrowMove != null) {
            val arrowHandle = when (arrowMove.amount) {
                TurnAmount.CW_90 -> arrowSingleCwMesh
                TurnAmount.CCW_90 -> arrowSingleCcwMesh
                TurnAmount.HALF_180 -> arrowDoubleCwMesh
            }
            CurvedArrowMesh.faceOrientationMatrix(arrowMove.face, arrowFaceOrientMatrix)
            Mat4.multiply(anchorModelMatrix, arrowFaceOrientMatrix, arrowModelMatrix)
            Mat4.multiply(viewProjMatrix, arrowModelMatrix, mvpMatrix)

            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glUseProgram(arrowProgram)
            GLES30.glUniformMatrix4fv(arrowMvpLoc, 1, false, mvpMatrix, 0)
            GLES30.glUniform1f(arrowTimeLoc, elapsedSec)
            if (arrowMove.amount == TurnAmount.HALF_180) {
                // Warm amber-cyan accent for 180° double turns
                GLES30.glUniform4f(arrowColorLoc, 1.0f, 0.72f, 0.18f, 0.92f)
            } else {
                // Crisp luminous sky-cyan guide accent
                GLES30.glUniform4f(arrowColorLoc, 0.24f, 0.76f, 1.0f, 0.92f)
            }
            drawMesh(arrowHandle)
            GLES30.glEnable(GLES30.GL_CULL_FACE)
        }

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)

        // 6. Emit throttled UI callbacks & keep power mode synchronized
        emitThrottledCallbacks(state, arrowMove, orbiting)
        updateContinuousRenderFlag(state)
        checkGlError()
    }

    // --- Shader & Geometry setup ---

    private fun compilePrograms() {
        cubeProgram = CubeShaders.linkProgram(
            CubeShaders.CUBE_VERTEX_SHADER,
            CubeShaders.CUBE_FRAGMENT_SHADER,
        )
        cubeMvpLoc = GLES30.glGetUniformLocation(cubeProgram, "uMVP")
        cubeModelLoc = GLES30.glGetUniformLocation(cubeProgram, "uModel")
        cubeNormalMatrixLoc = GLES30.glGetUniformLocation(cubeProgram, "uNormalMatrix")
        cubeCameraPosLoc = GLES30.glGetUniformLocation(cubeProgram, "uCameraPos")
        cubeTimeLoc = GLES30.glGetUniformLocation(cubeProgram, "uTime")

        arrowProgram = CubeShaders.linkProgram(
            CubeShaders.ARROW_VERTEX_SHADER,
            CubeShaders.ARROW_FRAGMENT_SHADER,
        )
        arrowMvpLoc = GLES30.glGetUniformLocation(arrowProgram, "uMVP")
        arrowTimeLoc = GLES30.glGetUniformLocation(arrowProgram, "uTime")
        arrowColorLoc = GLES30.glGetUniformLocation(arrowProgram, "uBaseColor")

        shadowProgram = CubeShaders.linkProgram(
            CubeShaders.SHADOW_VERTEX_SHADER,
            CubeShaders.SHADOW_FRAGMENT_SHADER,
        )
        shadowMvpLoc = GLES30.glGetUniformLocation(shadowProgram, "uMVP")
        shadowOpacityLoc = GLES30.glGetUniformLocation(shadowProgram, "uOpacity")
    }

    private fun uploadStaticMeshes() {
        // Ground contact shadow quad at y = -2.05f
        val s = 2.65f
        val y = SHADOW_Y
        val shadowVerts = floatArrayOf(
            -s, y, -s, 0f, 0f,
            -s, y, s, 0f, 1f,
            s, y, s, 1f, 1f,
            s, y, -s, 1f, 0f,
        )
        val shadowIndices = intArrayOf(0, 1, 2, 0, 2, 3)
        uploadUvMesh(shadowQuadMesh, shadowVerts, shadowIndices)

        // Arrow ribbons (single CW, single CCW, double-chevron 180°)
        val singleCw = CurvedArrowMesh.build(isDoubleTurn = false, isCounterClockwise = false)
        uploadUvMesh(arrowSingleCwMesh, singleCw.vertices, singleCw.indices)

        val singleCcw = CurvedArrowMesh.build(isDoubleTurn = false, isCounterClockwise = true)
        uploadUvMesh(arrowSingleCcwMesh, singleCcw.vertices, singleCcw.indices)

        val doubleCw = CurvedArrowMesh.build(isDoubleTurn = true, isCounterClockwise = false)
        uploadUvMesh(arrowDoubleCwMesh, doubleCw.vertices, doubleCw.indices)
    }

    private fun ensureStyleGeometry(style: CubeVisualStyle) {
        if (cachedStyle == style && cachedCubieBody != null && cachedFaceletMeshes != null) return
        val body = ProceduralCubeMesh.createCubieBody(style)
        val localPatch = ProceduralCubeMesh.createLocalStickerPatch(style)
        val facelets = Array(54) { idx ->
            ProceduralCubeMesh.transformStickerToFacelet(localPatch, idx)
        }
        cachedStyle = style
        cachedCubieBody = body
        cachedFaceletMeshes = facelets
    }

    private fun rebuildCubeBatches(state: CubeSceneState, activeSliceFace: FaceId?) {
        ensureStyleGeometry(state.visualStyle)
        val bodyMesh = cachedCubieBody!!
        val faceletMeshes = cachedFaceletMeshes!!

        // Build cubie body batches (static + active slice)
        val bodyColor = ProceduralCubeMesh.bodyColorArgb(state.visualStyle)
        val br = argbRed(bodyColor)
        val bg = argbGreen(bodyColor)
        val bb = argbBlue(bodyColor)

        val staticBodyPositions = ArrayList<IntVec3>(27)
        val activeBodyPositions = ArrayList<IntVec3>(9)
        for (pos in CubeCoordinateMapping.ALL_CUBIE_POSITIONS) {
            if (activeSliceFace != null && CubeCoordinateMapping.isCubieInFaceSlice(pos, activeSliceFace)) {
                activeBodyPositions.add(pos)
            } else {
                staticBodyPositions.add(pos)
            }
        }
        uploadColoredBatch(
            handle = staticBodyMesh,
            vertices = packBodies(bodyMesh, staticBodyPositions, br, bg, bb),
            indices = packBodyIndices(bodyMesh, staticBodyPositions.size),
        )
        uploadColoredBatch(
            handle = activeBodyMesh,
            vertices = packBodies(bodyMesh, activeBodyPositions, br, bg, bb),
            indices = packBodyIndices(bodyMesh, activeBodyPositions.size),
        )

        // Build sticker batches (static + active slice)
        val staticStickers = ArrayList<Int>(54)
        val activeStickers = ArrayList<Int>(21)
        for (idx in 0 until 54) {
            val (cubiePos, _) = FaceCoordinateBasis.stickerPositionAndNormal(idx)
            if (activeSliceFace != null && CubeCoordinateMapping.isCubieInFaceSlice(cubiePos, activeSliceFace)) {
                activeStickers.add(idx)
            } else {
                staticStickers.add(idx)
            }
        }
        uploadColoredBatch(
            handle = staticStickerMesh,
            vertices = packStickers(faceletMeshes, staticStickers, state),
            indices = packStickerIndices(faceletMeshes, staticStickers),
        )
        uploadColoredBatch(
            handle = activeStickerMesh,
            vertices = packStickers(faceletMeshes, activeStickers, state),
            indices = packStickerIndices(faceletMeshes, activeStickers),
        )
    }

    private fun packBodies(
        bodyMesh: MeshData,
        positions: List<IntVec3>,
        r: Float,
        g: Float,
        b: Float,
    ): FloatArray {
        val out = FloatArray(positions.size * bodyMesh.vertexCount * COLORED_FLOATS_PER_VERTEX)
        val src = bodyMesh.vertices
        var dst = 0
        for (pos in positions) {
            val tx = pos.x.toFloat()
            val ty = pos.y.toFloat()
            val tz = pos.z.toFloat()
            var i = 0
            while (i < src.size) {
                out[dst++] = src[i] + tx
                out[dst++] = src[i + 1] + ty
                out[dst++] = src[i + 2] + tz
                out[dst++] = src[i + 3]
                out[dst++] = src[i + 4]
                out[dst++] = src[i + 5]
                out[dst++] = r
                out[dst++] = g
                out[dst++] = b
                out[dst++] = 1f
                out[dst++] = 0f // aErrorPulse
                out[dst++] = 0f // aConfidenceLow
                i += MeshData.FLOATS_PER_VERTEX
            }
        }
        return out
    }

    private fun packBodyIndices(bodyMesh: MeshData, count: Int): IntArray {
        val out = IntArray(count * bodyMesh.indexCount)
        val src = bodyMesh.indices
        val stride = bodyMesh.vertexCount
        var dst = 0
        for (c in 0 until count) {
            val base = c * stride
            for (k in src.indices) {
                out[dst++] = src[k] + base
            }
        }
        return out
    }

    private fun packStickers(
        faceletMeshes: Array<MeshData>,
        faceletIndices: List<Int>,
        state: CubeSceneState,
    ): FloatArray {
        var totalVerts = 0
        for (idx in faceletIndices) {
            totalVerts += faceletMeshes[idx].vertexCount
        }
        val out = FloatArray(totalVerts * COLORED_FLOATS_PER_VERTEX)
        var dst = 0
        for (idx in faceletIndices) {
            val patch = faceletMeshes[idx]
            val src = patch.vertices
            val stickerFace = state.faceletCube[idx]
            val argb = if (stickerFace != null) {
                state.palette.faceColorsArgb[stickerFace] ?: ProceduralCubeMesh.UNPAINTED_STICKER_COLOR_ARGB
            } else {
                ProceduralCubeMesh.UNPAINTED_STICKER_COLOR_ARGB
            }
            val r = argbRed(argb)
            val g = argbGreen(argb)
            val b = argbBlue(argb)
            val errMask = if (idx in state.highlightedFacelets) 1f else 0f
            val lowConf = if (idx in state.lowConfidenceFacelets) 1f else 0f

            var i = 0
            while (i < src.size) {
                out[dst++] = src[i]
                out[dst++] = src[i + 1]
                out[dst++] = src[i + 2]
                out[dst++] = src[i + 3]
                out[dst++] = src[i + 4]
                out[dst++] = src[i + 5]
                out[dst++] = r
                out[dst++] = g
                out[dst++] = b
                out[dst++] = 1f
                out[dst++] = errMask
                out[dst++] = lowConf
                i += MeshData.FLOATS_PER_VERTEX
            }
        }
        return out
    }

    private fun packStickerIndices(
        faceletMeshes: Array<MeshData>,
        faceletIndices: List<Int>,
    ): IntArray {
        var totalIndices = 0
        for (idx in faceletIndices) {
            totalIndices += faceletMeshes[idx].indexCount
        }
        val out = IntArray(totalIndices)
        var dst = 0
        var base = 0
        for (idx in faceletIndices) {
            val patch = faceletMeshes[idx]
            val src = patch.indices
            for (k in src.indices) {
                out[dst++] = src[k] + base
            }
            base += patch.vertexCount
        }
        return out
    }

    private fun uploadColoredBatch(handle: GlMeshHandle, vertices: FloatArray, indices: IntArray) {
        if (indices.isEmpty() || vertices.isEmpty()) {
            handle.indexCount = 0
            return
        }
        if (handle.vao == 0) {
            val vao = IntArray(1)
            val bufs = IntArray(2)
            GLES30.glGenVertexArrays(1, vao, 0)
            GLES30.glGenBuffers(2, bufs, 0)
            handle.vao = vao[0]
            handle.vbo = bufs[0]
            handle.ebo = bufs[1]
        }

        val vBuf = toFloatBuffer(vertices)
        val iBuf = toIntBuffer(indices)
        val strideBytes = COLORED_FLOATS_PER_VERTEX * 4

        GLES30.glBindVertexArray(handle.vao)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, handle.vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vBuf, GLES30.GL_DYNAMIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, handle.ebo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, iBuf, GLES30.GL_DYNAMIC_DRAW)

        // 0: aPos (vec3)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, strideBytes, 0)
        // 1: aNormal (vec3)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, strideBytes, 3 * 4)
        // 2: aColor (vec4)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, strideBytes, 6 * 4)
        // 3: aErrorPulse (float)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, strideBytes, 10 * 4)
        // 4: aConfidenceLow (float)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, strideBytes, 11 * 4)

        GLES30.glBindVertexArray(0)
        handle.indexCount = indices.size
    }

    private fun uploadUvMesh(handle: GlMeshHandle, vertices: FloatArray, indices: IntArray) {
        if (handle.vao == 0) {
            val vao = IntArray(1)
            val bufs = IntArray(2)
            GLES30.glGenVertexArrays(1, vao, 0)
            GLES30.glGenBuffers(2, bufs, 0)
            handle.vao = vao[0]
            handle.vbo = bufs[0]
            handle.ebo = bufs[1]
        }

        val vBuf = toFloatBuffer(vertices)
        val iBuf = toIntBuffer(indices)
        val strideBytes = 5 * 4

        GLES30.glBindVertexArray(handle.vao)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, handle.vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, vertices.size * 4, vBuf, GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, handle.ebo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, indices.size * 4, iBuf, GLES30.GL_STATIC_DRAW)

        // 0: aPos (vec3)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, strideBytes, 0)
        // 1: aTexCoord / aUV (vec2)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, strideBytes, 3 * 4)

        GLES30.glBindVertexArray(0)
        handle.indexCount = indices.size
    }

    private fun drawMesh(handle: GlMeshHandle) {
        if (handle.vao == 0 || handle.indexCount <= 0) return
        GLES30.glBindVertexArray(handle.vao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, handle.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }

    // --- Projection & Callback Throttling ---

    private fun updateProjectionMatrix() {
        val aspect = viewportW.toFloat() / viewportH.toFloat()
        Mat4.perspective(FOV_Y_DEG, aspect, NEAR_PLANE, FAR_PLANE, projMatrix)
    }

    private fun effectiveCameraDistance(): Float {
        val aspect = (viewportW.toFloat() / viewportH.toFloat()).coerceAtLeast(0.4f)
        val tanHalfY = tan(Math.toRadians((FOV_Y_DEG * 0.5f).toDouble())).toFloat()
        val tanHalfX = tanHalfY * aspect
        val minFitDist = CUBE_FIT_RADIUS / tanHalfX
        return max(camera.distance, minFitDist).coerceIn(
            CameraChoreographer.MIN_DISTANCE,
            CameraChoreographer.MAX_DISTANCE,
        )
    }

    private fun updateContinuousRenderFlag(state: CubeSceneState) {
        val required = moveAnimator.isAnimatingTurn ||
            camera.isOrbiting ||
            state.activeMove != null ||
            state.highlightedFacelets.isNotEmpty() ||
            state.lowConfidenceFacelets.isNotEmpty()
        val previous = continuousRenderActive.getAndSet(required)
        if (required != previous) {
            onContinuousRenderRequiredChanged?.invoke(required)
        }
    }

    private fun emitThrottledCallbacks(
        state: CubeSceneState,
        arrowMove: Move?,
        isOrbiting: Boolean,
    ) {
        val nowMs = SystemClock.uptimeMillis()

        // Camera view label (~30 Hz while moving, or immediately on label change)
        val label = camera.classifyViewLabel()
        if (label != lastCameraLabel && (nowMs - lastCameraEmitMs >= CALLBACK_THROTTLE_MS || !isOrbiting)) {
            lastCameraLabel = label
            lastCameraEmitMs = nowMs
            onCameraViewChanged?.invoke(label)
        }

        // 180° double-turn projected pill badge (~30 Hz while moving, immediate clear)
        val badgeCallback = onDoubleTurnBadgeProjected
        if (badgeCallback != null) {
            if (arrowMove != null && arrowMove.amount == TurnAmount.HALF_180) {
                if (nowMs - lastBadgeEmitMs >= CALLBACK_THROTTLE_MS ||
                    !lastEmittedBadgeVisible ||
                    lastEmittedBadgeText != CurvedArrowMesh.DOUBLE_TURN_BADGE_TEXT
                ) {
                    val badge = ArrowProjection.projectDoubleTurnBadge(
                        move = arrowMove,
                        cubeModelMatrix = anchorModelMatrix,
                        viewProjMatrix = viewProjMatrix,
                        viewportW = viewportW,
                        viewportH = viewportH,
                    )
                    lastBadgeEmitMs = nowMs
                    lastEmittedBadgeVisible = badge?.visible == true
                    lastEmittedBadgeText = badge?.text
                    badgeCallback.invoke(badge)
                }
            } else if (lastEmittedBadgeVisible || lastEmittedBadgeText != null) {
                lastEmittedBadgeVisible = false
                lastEmittedBadgeText = null
                lastBadgeEmitMs = nowMs
                badgeCallback.invoke(null)
            }
        }
    }

    private fun argbRed(argb: Long): Float = ((argb shr 16) and 0xFFL) / 255f
    private fun argbGreen(argb: Long): Float = ((argb shr 8) and 0xFFL) / 255f
    private fun argbBlue(argb: Long): Float = (argb and 0xFFL) / 255f

    private fun toFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }

    private fun toIntBuffer(data: IntArray): IntBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asIntBuffer()
            .apply {
                put(data)
                position(0)
            }

    companion object {
        private const val COLORED_FLOATS_PER_VERTEX = 12
        private const val FOV_Y_DEG = 42f
        private const val NEAR_PLANE = 0.5f
        private const val FAR_PLANE = 35f
        private const val CUBE_FIT_RADIUS = 2.45f
        private const val SHADOW_Y = -2.05f
        private const val CALLBACK_THROTTLE_MS = 33L
    }
}
