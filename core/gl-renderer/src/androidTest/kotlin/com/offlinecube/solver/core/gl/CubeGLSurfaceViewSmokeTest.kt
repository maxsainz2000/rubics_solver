package com.offlinecube.solver.core.gl

import android.opengl.GLES30
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.CubeVisualStyle
import com.offlinecube.solver.core.cube.FaceId
import com.offlinecube.solver.core.cube.FaceletCube
import com.offlinecube.solver.core.cube.Move
import com.offlinecube.solver.core.cube.TurnAmount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Instrumented smoke test verifying [CubeGLSurfaceView] creation, `onPause`/`onResume`
 * EGL lifecycle recovery, scene updates, move enqueueing, and zero recorded GL errors.
 */
@RunWith(AndroidJUnit4::class)
class CubeGLSurfaceViewSmokeTest {
    @Test
    fun surfaceViewCreatesUpdatesAndRecoversAcrossPauseResumeWithZeroGlError() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val readyLatch = CountDownLatch(1)
        var view: CubeGLSurfaceView? = null

        instrumentation.runOnMainSync {
            val created = CubeGLSurfaceView(context)
            created.layout(0, 0, 480, 800)
            created.updateSceneState(
                CubeSceneState(
                    faceletCube = FaceletCube.solved(),
                    palette = ColorPalette.Standard,
                    visualStyle = CubeVisualStyle.CLASSIC_STICKERED,
                    activeMove = Move(FaceId.U, TurnAmount.HALF_180),
                    enableMotionPreview = true,
                    interactionMode = CubeInteractionMode.SOLVE,
                ),
            )
            created.onResume()
            created.onPause()
            created.onResume()
            created.orbitToFace(FaceId.B)
            created.enqueueMoveAnimation(Move(FaceId.R, TurnAmount.CW_90), playbackSpeed = 2f)
            created.updateSceneState(
                CubeSceneState(
                    faceletCube = FaceletCube.blankWithLockedCenters(),
                    palette = ColorPalette.ColorblindSafe,
                    visualStyle = CubeVisualStyle.STICKERLESS,
                    interactionMode = CubeInteractionMode.PAINT,
                ),
            )
            created.resetCamera()
            view = created
            readyLatch.countDown()
        }

        readyLatch.await(5, TimeUnit.SECONDS)
        val surfaceView = requireNotNull(view)
        assertNotNull(surfaceView)
        assertEquals(GLES30.GL_NO_ERROR, surfaceView.lastGlError)
        assertEquals(GLES30.GL_NO_ERROR, surfaceView.checkGlError())
    }
}
