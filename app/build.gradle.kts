import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.offlinecube.solver"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.offlinecube.solver"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Signed with debug keystore so sideloadable release APKs install directly on devices
            // without requiring a separate Play Store upload key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core:cube"))
    implementation(project(":core:solver"))
    implementation(project(":core:storage"))
    implementation(project(":core:gl-renderer"))
    implementation(project(":feature:input"))
    implementation(project(":feature:solve"))
    // Phase 2 camera scanner (adds CAMERA permission to merged manifest when enabled):
    implementation(project(":feature:camera"))

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit4)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
}

tasks.register("verifyOfflineManifest") {
    group = "verification"
    description = "Verifies merged debug manifest has no INTERNET/ACCESS_NETWORK_STATE permissions and requires OpenGL ES 3.0."
    dependsOn("processDebugMainManifest")

    val manifestFile = layout.buildDirectory.file(
        "intermediates/merged_manifest/debug/processDebugMainManifest/AndroidManifest.xml"
    )
    inputs.file(manifestFile)

    doLast {
        val file = manifestFile.get().asFile
        if (!file.exists()) {
            throw GradleException("Merged manifest not found at: ${file.absolutePath}")
        }
        val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }.newDocumentBuilder().parse(file)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val forbidden = setOf(
            "android.permission.INTERNET",
            "android.permission.ACCESS_NETWORK_STATE"
        )
        val found = mutableListOf<String>()
        for (tag in listOf("uses-permission", "uses-permission-sdk-23")) {
            val nodes = doc.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as org.w3c.dom.Element
                val name = el.getAttributeNS(androidNs, "name")
                    .ifEmpty { el.getAttribute("android:name") }
                if (name in forbidden) {
                    found.add(name)
                }
            }
        }
        if (found.isNotEmpty()) {
            throw GradleException(
                "Offline manifest policy violated! Found forbidden permission(s): ${found.joinToString(", ")} in ${file.absolutePath}"
            )
        }
        val features = doc.getElementsByTagName("uses-feature")
        var hasGles30 = false
        for (i in 0 until features.length) {
            val el = features.item(i) as org.w3c.dom.Element
            val glEs = el.getAttributeNS(androidNs, "glEsVersion")
                .ifEmpty { el.getAttribute("android:glEsVersion") }
            val required = el.getAttributeNS(androidNs, "required")
                .ifEmpty { el.getAttribute("android:required") }
            if (glEs == "0x00030000" && required == "true") {
                hasGles30 = true
            }
        }
        if (!hasGles30) {
            throw GradleException(
                "Merged manifest is missing required OpenGL ES 3.0 feature declaration (android:glEsVersion=\"0x00030000\" android:required=\"true\") in ${file.absolutePath}"
            )
        }
        logger.lifecycle("Offline manifest check passed: no forbidden network permissions and GLES 3.0 required in ${file.name}")
    }
}
