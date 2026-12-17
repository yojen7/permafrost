// StrongBox probe: a throwaway test app, debug builds only. No AndroidX, no third-party
// libraries: the Kotlin standard library and the platform API, nothing else.

buildscript {
    repositories {
        mavenCentral()
    }
    dependencies {
        // AGP 9 compiles Kotlin itself, with the Kotlin Gradle plugin it finds on the build
        // classpath (2.2.10 by default). Ask for 2.5.0, the version the app's build resolves,
        // so both builds use the same Kotlin compiler.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0")
    }
}

plugins {
    // Same version as the app (gradle/libs.versions.toml in the repository root).
    id("com.android.application") version "9.5.3"
}

val sharedDeviceKeySpec = tasks.register<Sync>("copyDeviceKeySpec") {
    from("../../app/src/main/java/io/github/yojen7/permafrost/core/storage/DeviceKeySpec.kt")
    into(layout.buildDirectory.dir("generated/deviceKeySpec"))
}

android {
    namespace = "io.github.yojen7.permafrost.probe"
    // Same compile SDK as the app (Android 37.1).
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.yojen7.permafrost.probe"
        minSdk = 35
        targetSdk = 36
        versionCode = 1
        versionName = "0.0.1"
    }

    sourceSets.getByName("main").java.srcDir(sharedDeviceKeySpec)

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

base.archivesName.set("permafrost-strongbox-probe-${android.defaultConfig.versionName}")

dependencies {
    // The Kotlin standard library only. Its one dependency, org.jetbrains:annotations, holds
    // compile-time annotations that nothing reads at run time; leave it out of the APK.
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.5.0") {
        exclude(group = "org.jetbrains", module = "annotations")
    }
}
