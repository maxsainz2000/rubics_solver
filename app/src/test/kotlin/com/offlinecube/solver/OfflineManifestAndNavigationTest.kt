package com.offlinecube.solver

import androidx.compose.runtime.Composable
import com.offlinecube.solver.core.cube.ColorPalette
import com.offlinecube.solver.core.cube.OrientationAnchor
import com.offlinecube.solver.feature.camera.CameraCubeInputSource
import com.offlinecube.solver.feature.input.CubeDraftResult
import com.offlinecube.solver.feature.input.CubeInputSource
import com.offlinecube.solver.feature.input.CubeInputSourceMetadata
import com.offlinecube.solver.feature.input.CubeInputSourceRegistry
import com.offlinecube.solver.navigation.AppRoutes
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineManifestAndNavigationTest {

    @Test
    fun appRoutes_buildAndDecodeCleanly() {
        assertEquals("input", AppRoutes.INPUT)
        assertEquals("solve/0", AppRoutes.solveRoute(AppRoutes.RESTORE_SESSION_KEY))
        assertEquals("solve/42", AppRoutes.solveRoute(42L))

        val cameraRoute = AppRoutes.captureRoute(CameraCubeInputSource.SOURCE_ID)
        assertEquals("capture/camera_scanner", cameraRoute)
        assertEquals(
            CameraCubeInputSource.SOURCE_ID,
            AppRoutes.decodeSourceId(cameraRoute.removePrefix("capture/")),
        )

        val specialId = "source with/slash+plus"
        val encoded = AppRoutes.captureRoute(specialId).removePrefix("capture/")
        assertEquals(specialId, AppRoutes.decodeSourceId(encoded))
    }

    @Test
    fun inputSourceRegistry_registersCameraSourceAndReturnsNullForUnknown() {
        val cameraSource = CameraCubeInputSource()
        val registry = CubeInputSourceRegistry(sources = listOf(cameraSource))

        val found = registry.findById(CameraCubeInputSource.SOURCE_ID)
        assertNotNull(found)
        assertEquals("Scan Cube", found?.metadata?.label)
        assertTrue(found?.metadata?.requiresCameraPermission == true)
        assertNull(registry.findById("nonexistent_source"))

        val fakeSource = object : CubeInputSource {
            override val metadata = CubeInputSourceMetadata(
                id = "fake_nfc",
                label = "Fake",
                requiresCameraPermission = false,
            )

            @Composable
            override fun RenderCaptureScreen(
                anchor: OrientationAnchor,
                palette: ColorPalette,
                onResult: (CubeDraftResult) -> Unit,
                onCancel: () -> Unit,
            ) = Unit
        }
        val extendedRegistry = CubeInputSourceRegistry(listOf(cameraSource, fakeSource))
        assertNotNull(extendedRegistry.findById("fake_nfc"))
    }

    @Test
    fun appSourceManifest_declaresZeroPermissionsAndRequiresGles30AndPredictiveBack() {
        val manifestFile = findAppManifestFile()
        assertTrue("Expected app AndroidManifest.xml at ${manifestFile.absolutePath}", manifestFile.isFile)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(manifestFile)

        val usesPermissions = doc.getElementsByTagName("uses-permission")
        assertEquals("app manifest must declare zero <uses-permission> entries", 0, usesPermissions.length)
        val usesPermissions23 = doc.getElementsByTagName("uses-permission-sdk-23")
        assertEquals("app manifest must declare zero <uses-permission-sdk-23> entries", 0, usesPermissions23.length)

        val features = doc.getElementsByTagName("uses-feature")
        var hasRequiredGles30 = false
        for (i in 0 until features.length) {
            val el = features.item(i) as org.w3c.dom.Element
            val glEs = el.getAttributeNS(androidNs, "glEsVersion")
            val required = el.getAttributeNS(androidNs, "required")
            if (glEs == "0x00030000" && required == "true") {
                hasRequiredGles30 = true
            }
        }
        assertTrue("app manifest must require OpenGL ES 3.0", hasRequiredGles30)

        val application = doc.getElementsByTagName("application").item(0) as org.w3c.dom.Element
        assertEquals(
            "app manifest must enable predictive back",
            "true",
            application.getAttributeNS(androidNs, "enableOnBackInvokedCallback"),
        )
    }

    private fun findAppManifestFile(): File {
        val direct = File("src/main/AndroidManifest.xml")
        if (direct.isFile) return direct
        return File("app/src/main/AndroidManifest.xml")
    }
}
