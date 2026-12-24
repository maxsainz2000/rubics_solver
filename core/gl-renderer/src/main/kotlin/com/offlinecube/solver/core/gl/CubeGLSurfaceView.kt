package com.offlinecube.solver.core.gl

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.MotionEvent
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.Move
import kotlin.math.hypot

/**
 * Custom OpenGL ES 3.0 [GLSurfaceView] hosting [CubeRenderer] with:
 * - Automatic `RENDERMODE_WHEN_DIRTY` / `RENDERMODE_CONTINUOUSLY` power switching
 * - `8 dp` touch disambiguation (short tap -> `onStickerTapped` in `PAINT` mode; drag -> arcball orbit)
 * - Lock-free `AtomicReference` scene updates + `queueEvent` discrete commands
 * - Zero-error helper [lastGlError] / [checkGlError] for instrumented smoke verification
 */
class CubeGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private val renderer = CubeRenderer()
    private val dragThresholdPx: Float = DRAG_THRESHOLD_DP * resources.displayMetrics.density

    private var downX: Float = 0f
    private var downY: Float = 0f
    private var lastX: Float = 0f
    private var lastY: Float = 0f
    private var isDragging: Boolean = false

    @Volatile
    var isContinuousRenderActive: Boolean = false
        private set

    var onStickerTapped: ((faceletIndex: Int) -> Unit)? = null

    var onCameraViewChanged: ((label: String) -> Unit)? = null
        set(value) {
            field = value
            renderer.onCameraViewChanged = if (value != null) {
                { label -> post { value(label) } }
            } else {
                null
            }
        }

    var onDoubleTurnBadgeProjected: ((badge: ProjectedArrowBadge?) -> Unit)? = null
        set(value) {
            field = value
            renderer.onDoubleTurnBadgeProjected = if (value != null) {
                { badge -> post { value(badge) } }
            } else {
                null
            }
        }

    /** Most recent OpenGL error captured by the renderer (`GLES30.GL_NO_ERROR == 0`). */
    val lastGlError: Int get() = renderer.lastGlError

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        preserveEGLContextOnPause = true
        renderer.onContinuousRenderRequiredChanged = { required ->
            post { applyRenderMode(required) }
        }
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    /** Atomically publishes a new immutable [CubeSceneState] and requests a frame redraw. */
    fun updateSceneState(state: CubeSceneState) {
        renderer.updateSceneState(state)
        requestRender()
    }

    /** Animates a full 90°/180° slice turn and fires [onComplete] on the main thread when settled. */
    fun enqueueMoveAnimation(
        move: Move,
        playbackSpeed: Float = 1f,
        onComplete: () -> Unit = {},
    ) {
        queueEvent {
            renderer.enqueueMoveAnimation(
                move = move,
                playbackSpeed = playbackSpeed,
                onComplete = { post(onComplete) },
            )
            requestRender()
        }
    }

    /** Smoothly auto-orbits the camera to frame physical [face] in the current holding anchor. */
    fun orbitToFace(face: FaceId) {
        queueEvent {
            renderer.orbitToFace(face)
            requestRender()
        }
    }

    /** Smoothly auto-orbits the camera toward the centroid of physical facelet [indices]. */
    fun orbitToFacelets(indices: Set<Int>) {
        queueEvent {
            renderer.orbitToFacelets(indices)
            requestRender()
        }
    }

    /** Smoothly returns the camera to the isometric home view `(+35°, +28°)`. */
    fun resetCamera() {
        queueEvent {
            renderer.resetCamera()
            requestRender()
        }
    }

    /** Returns the most recent OpenGL error recorded on the GL thread (`GLES30.GL_NO_ERROR == 0`). */
    fun checkGlError(): Int = renderer.lastGlError

    private fun applyRenderMode(continuous: Boolean) {
        isContinuousRenderActive = continuous
        renderMode = if (continuous) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY
        if (!continuous) {
            requestRender()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dxTotal = event.x - downX
                val dyTotal = event.y - downY
                if (!isDragging && hypot(dxTotal, dyTotal) >= dragThresholdPx) {
                    isDragging = true
                    queueEvent {
                        renderer.setUserDragging(true)
                    }
                }
                if (isDragging) {
                    val dx = event.x - lastX
                    val dy = event.y - lastY
                    val deltaYaw = -dx * DRAG_SENSITIVITY_DEG_PER_PX
                    val deltaPitch = dy * DRAG_SENSITIVITY_DEG_PER_PX
                    queueEvent {
                        renderer.onUserDragDelta(deltaYaw, deltaPitch)
                    }
                    requestRender()
                }
                lastX = event.x
                lastY = event.y
                return true
            }

            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (isDragging) {
                    isDragging = false
                    queueEvent {
                        renderer.setUserDragging(false)
                    }
                    requestRender()
                } else {
                    performClick()
                    val state = renderer.getCurrentSceneState()
                    if (state.interactionMode == CubeInteractionMode.PAINT) {
                        val hit = renderer.pickStickerAt(event.x, event.y)
                        if (hit != null) {
                            onStickerTapped?.invoke(hit.faceletIndex)
                        }
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (isDragging) {
                    isDragging = false
                    queueEvent {
                        renderer.setUserDragging(false)
                    }
                    requestRender()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    companion object {
        const val DRAG_THRESHOLD_DP: Float = 8f
        private const val DRAG_SENSITIVITY_DEG_PER_PX = 0.28f
    }
}
