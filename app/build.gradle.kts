plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

/** Upstream Syncthing release bundled as the sync engine (see scripts/engine/). */
val engineVersion = "v2.2.0"

/** Every Android ABI the engine must be bundled for. */
val engineAbis = listOf(
    "arm64-v8a" to "arm64",
    "armeabi-v7a" to "arm",
    "x86" to "386",
    "x86_64" to "amd64",
)

android {
    namespace = "io.syncserve.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.syncserve.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // JGit (the Git engine of the embedded server) is a plain Java
        // library; desugaring backports the handful of newer java.* APIs it
        // touches on devices below the library's compile baseline.
        isCoreLibraryDesugaringEnabled = true
    }

    buildFeatures {
        compose = true
    }

    packaging {
        jniLibs {
            // Keep the Go engine uncompressed and extractable so it can be
            // executed from nativeLibraryDir, mirroring Syncthing-Fork.
            useLegacyPackaging = true
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Git hosting: JGit implements the repository itself plus the smart
    // HTTP protocol (UploadPack/ReceivePack, the same machinery as
    // git-http-backend), NanoHTTPD is the embedded HTTP endpoint, ZXing
    // renders the pairing QR code. JGit needs core library desugaring on
    // older devices - see compileOptions.
    implementation("org.eclipse.jgit:org.eclipse.jgit:6.10.0.202406032230-r")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.3")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.3")
}

// ---------------------------------------------------------------------------
// Engine (Go) tasks
// ---------------------------------------------------------------------------

/**
 * Verifies that the prebuilt engine binaries are bundled for every ABI.
 * Wired into preBuild so an incomplete checkout fails fast with a clear
 * message instead of shipping an APK whose engine can never start.
 */
tasks.register("verifyEngine") {
    group = "syncserve"
    description = "Checks that the bundled engine binaries exist for every ABI."
    doLast {
        var ok = true
        for ((abi, _) in engineAbis) {
            val f = file("src/main/jniLibs/$abi/libsyncthingnative.so")
            if (!f.exists() || f.length() < 1_000_000) {
                logger.error("Engine binary missing or too small: ${f.path}")
                ok = false
            } else {
                logger.lifecycle("Engine $abi: %.1f MB (syncthing $engineVersion)"
                    .format(f.length() / 1e6))
            }
        }
        if (!ok) {
            throw GradleException(
                "Engine binaries incomplete. Run ./gradlew buildEngine " +
                    "(requires Go and the Android NDK) - see scripts/engine/build-engine.sh."
            )
        }
    }
}

/**
 * Cross-compiles the pinned Syncthing engine into app/src/main/jniLibs for
 * all ABIs. Requires Go (1.26+) and an Android NDK; see the script header
 * for how the NDK is located.
 */
tasks.register<Exec>("buildEngine") {
    group = "syncserve"
    description = "Cross-compiles the Syncthing $engineVersion engine into app/src/main/jniLibs (needs Go + Android NDK)."
    workingDir = rootProject.projectDir
    commandLine("bash", "scripts/engine/build-engine.sh")
    environment("SYNC_SERVE_ENGINE_VERSION", engineVersion)
}

tasks.named("preBuild") { dependsOn("verifyEngine") }
