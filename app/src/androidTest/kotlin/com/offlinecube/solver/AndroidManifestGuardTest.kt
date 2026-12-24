package com.offlinecube.solver

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.offlinecube.solver.feature.camera.CameraCubeInputSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidManifestGuardTest {

    @Test
    fun mergedPackagePermissions_excludeInternetAndNetworkState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val packageManager = context.packageManager
        val packageInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        }

        val requested = packageInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(
            "android.permission.INTERNET must never be present in merged APK permissions",
            Manifest.permission.INTERNET in requested,
        )
        assertFalse(
            "android.permission.ACCESS_NETWORK_STATE must never be present in merged APK permissions",
            Manifest.permission.ACCESS_NETWORK_STATE in requested,
        )
    }

    @Test
    fun solverApp_initializesAppContainerWithCameraInputSource() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as SolverApp
        val container = app.container
        assertNotNull(container.cubeSolver)
        assertNotNull(container.sessionRepository)
        assertNotNull(container.tableCacheStore)
        assertTrue(
            "CameraCubeInputSource must be registered in AppContainer",
            container.inputSourceRegistry.findById(CameraCubeInputSource.SOURCE_ID) != null,
        )
    }
}
