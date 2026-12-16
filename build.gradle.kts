// Top-level build file for the SyncServe project.
//
// SyncServe is a 100% Kotlin Android wrapper for the Syncthing engine,
// inspired by Syncthing-Fork (https://github.com/Catfriend1/syncthing-android).
//
// Hard rules for this repository:
//   - Wrapper sources are Kotlin only (no Java).
//   - No JavaScript, no Flutter/Dart, no Rust.
//   - UI is Jetpack Compose; builds use the Kotlin DSL.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.1.0" apply false
}
