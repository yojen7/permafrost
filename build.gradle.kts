// Top-level build file

// The Kotlin compiler is the Android plugin's own (built-in Kotlin), at the version named here
// rather than the plugin's default. This line names no new artifact: it is the Kotlin Gradle
// plugin the build has resolved all along.
buildscript {
    dependencies {
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
}