import java.security.MessageDigest

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

// Competition and trial share the same contour source set and offline model.
// Only the application ID and build/signing flags differ. Never sign a
// distribution package with a fallback debug key.
val studioDistribution = providers.gradleProperty("studioDistribution").isPresent
require(!studioDistribution || !providers.gradleProperty("studioProbe").isPresent) {
    "Build the isolated test APK with the trial only."
}
val scanModel = rootProject.file("verification/stereo-feasibility/fast.onnx")
val scanAssets = layout.buildDirectory.dir("generated/scan-assets")
val syncScanAssets = tasks.register<Sync>("syncScanAssets") {
    from(scanModel)
    into(scanAssets)
    doFirst {
        require(scanModel.isFile) { "Run python scripts/prepare_stereo.py to restore the pinned model." }
        require(fileDigest(scanModel) == "2c79bbb274dc0aef687a8732b987077e9e3aa26ff9dd653141cda48c57dad5d3")
    }
}
fun fileDigest(source: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    source.inputStream().buffered().use { input ->
        val block = ByteArray(262144)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            digest.update(block, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
tasks.matching { it.name == "mergeContourAssets" || it.name == "preContourBuild" }.configureEach {
    dependsOn(syncScanAssets)
}

android {
    namespace = "com.blankcanvas.spatial"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.blankcanvas.spatial"
        manifestPlaceholders["studioLabel"] = "@string/app_name"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.0.1-pico6.3.4"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
        ndk { abiFilters.add("arm64-v8a") }
        androidResources {
            noCompress += listOf("onnx", ".onnx", ".bundle", ".glb", ".ktx", ".usdz", ".obj", ".json")
        }
    }

    // The opt-in probe is a separate, locally signed test APK. No launch intents
    // or test controls are exposed by the studio itself.
    sourceSets["test"].java.srcDir("src/scanFixture/java")
    if (providers.gradleProperty("studioProbe").isPresent) {
        testBuildType = "contour"
        defaultConfig.testInstrumentationRunner = "com.blankcanvas.spatial.probe.StudioProbe"
        sourceSets["androidTest"].java.srcDir("src/studioProbe/java")
        sourceSets["androidTest"].java.srcDir("src/scanFixture/java")
    }

    if (studioDistribution) {
        signingConfigs.create("studioLocal") {
            storeFile = file(requireNotNull(System.getenv("STUDIO_SIGNING_FILE")))
            storeType = "PKCS12"
            storePassword = requireNotNull(System.getenv("STUDIO_SIGNING_PASSWORD"))
            keyPassword = storePassword
            keyAlias = "studio"
        }
    }
    buildTypes {
        // Side-by-side only. A contour trial must never replace the user's studio or its saves.
        create("contour") {
            initWith(getByName("debug"))
            applicationIdSuffix = if (studioDistribution) ".studio" else ".contour"
            if (!studioDistribution) manifestPlaceholders["studioLabel"] = "@string/trial_name"
            if (studioDistribution) {
                isDebuggable = false
                signingConfig = signingConfigs.getByName("studioLocal")
            }
            matchingFallbacks += "debug"
        }
        // Local PICO performance runs use the same signature and data as debug.
        // ART can compile this non-debuggable APK without requiring a release key.
        create("benchmark") {
            initWith(getByName("debug"))
            isDebuggable = false
            matchingFallbacks += "release"
        }
        release {
            // Keep PICO component names intact for the default cloud release.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    sourceSets["contour"].assets.srcDir(scanAssets)
    for (variant in listOf("debug", "release", "benchmark")) {
        sourceSets[variant].java.srcDir("src/withoutStereoAI/java")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    val ortCache = rootProject.file("verification/stereo-feasibility/onnxruntime-android-1.23.2.aar")
        .takeIf { it.isFile }
        ?: layout.buildDirectory.file("hybrid-scan/onnxruntime-android-1.23.2.aar").get().asFile
    if (ortCache.exists()) {
        require(fileDigest(ortCache) == "82048d1f462218adae4ba76477089ab0ba76093d84f733540066db1a8ba6b827")
        add("contourImplementation", files(ortCache))
    } else {
        add("contourImplementation", "com.microsoft.onnxruntime:onnxruntime-android:1.23.2")
    }
    // PICO Spatial SDK 6.3.4 BOM + Modules
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.foundation)
    implementation(libs.spatial.tracking)
    implementation(libs.spatial.sense)
    implementation(libs.spatial.ml.securemr)
    implementation(libs.spatial.ml.readback)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.design)

    // AndroidX & Coroutines
    implementation(libs.androidx.core.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.activity.compose)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    implementation(libs.kotlinx.coroutines.android)

    // Unit & Instrumentation Tests
    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    testImplementation(libs.kotlinx.coroutines.test)
    if (!providers.gradleProperty("studioProbe").isPresent) {
        androidTestImplementation(libs.androidx.junit)
        androidTestImplementation(libs.androidx.espresso.core)
    }
}

// Required by PICO Spatial UI so its spatial Compose fork is not shadowed by standard Compose UI.
configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
