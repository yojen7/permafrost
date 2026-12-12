import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

val targetSdkValue = 37
val minSdkValue = 35

/**
 * The source a build is made from, for the About screen to show: passed in by the build script
 * (`-Ppermafrost.sourceCommit=<full hash>`, `-Ppermafrost.sourceCommitDate=<commit date, UTC,
 * yyyy-MM-ddTHH:mm:ssZ>`, `-Ppermafrost.sourceTree=clean|dirty`), "unknown" when it passes none.
 * The commit date rather than the clock keeps two builds of one commit the same. No git is run
 * here. A value of another shape stops the build.
 */
val sourceProperty = { name: String, shape: Regex ->
    val value = providers.gradleProperty("permafrost.$name").getOrElse("unknown")
    if (value != "unknown" && !shape.matches(value)) {
        throw GradleException("permafrost.$name must match ${shape.pattern} or be unknown, not \"$value\"")
    }
    value
}
val sourceCommit = sourceProperty("sourceCommit", Regex("[0-9a-f]{40}"))
val sourceCommitDate = sourceProperty("sourceCommitDate", Regex("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}Z"))
val sourceTree = sourceProperty("sourceTree", Regex("clean|dirty"))

android {
    namespace = "com.gorunjinian.metrovault"
    // Android 37.1: a minor level can only be given through this block.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "io.github.yojen7.permafrost"
        minSdk = minSdkValue
        targetSdk = targetSdkValue
        versionCode = 1

        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Shown on the About screen (core/util/BuildVerification.kt)
        buildConfigField("String", "SOURCE_COMMIT", "\"$sourceCommit\"")
        buildConfigField("String", "SOURCE_COMMIT_DATE", "\"$sourceCommitDate\"")
        buildConfigField("String", "SOURCE_TREE", "\"$sourceTree\"")
        buildConfigField("String", "BITCOIN_KMP_VERSION", "\"${libs.versions.bitcoin.kmp.get()}\"")
        buildConfigField("String", "SECP256K1_KMP_VERSION", "\"${libs.versions.secp256k1.get()}\"")
    }

    // drop AGP's "Dependency metadata" APK signing block. The F-Droid
    // scanner rejects it as an extra signing block, and it can carry
    // non-deterministic data that would break reproducible builds.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // Release signing configuration
    signingConfigs {
        create("release") {
            val keystorePropertiesFile = rootProject.file("keystore.properties")
            if (keystorePropertiesFile.exists()) {
                val keystoreProperties = Properties()
                keystoreProperties.load(FileInputStream(keystorePropertiesFile))

                storeFile = file(keystoreProperties["storeFile"] as String)
                storePassword = keystoreProperties["storePassword"] as String
                keyAlias = keystoreProperties["keyAlias"] as String
                keyPassword = keystoreProperties["keyPassword"] as String
            } else {
                val envStorePath = System.getenv("KEYSTORE_PATH")
                if (!envStorePath.isNullOrEmpty()) {
                    storeFile = file(envStorePath)
                    storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
                    keyAlias = System.getenv("KEY_ALIAS") ?: ""
                    keyPassword = System.getenv("KEY_PASSWORD") ?: ""
                }
            }
        }
    }

    buildTypes {
        // Native code (secp256k1's JNI library) for arm64-v8a phones only in release; debug
        // builds add x86_64 for the emulator.
        debug {
            // A debug build can never update, or read the data of, a release install. Its device
            // key may be the emulator's (src/debug), and setup and unlock say so in a banner.
            applicationIdSuffix = ".debug"
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            ndk {
                abiFilters += "arm64-v8a"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // English-only app: keep just "en" so the dozens of unused transitive
    // AndroidX/Material translations are stripped from the APK.
    @Suppress("UnstableApiUsage")
    androidResources {
        localeFilters += listOf("en")
    }

    testOptions {
        unitTests {
            // Let JVM unit tests exercise production code that calls the Android framework
            // by returning default values from un-mocked framework calls instead of throwing.
            isReturnDefaultValues = true
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }

        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/license.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/notice.txt",
                "META-INF/versions/9/OSGI-INF/MANIFEST.MF",

                // Per-artifact license copies AndroidX ships under
                // META-INF/androidx/**; ~22 KB compressed, none of it read at
                // runtime.
                "META-INF/androidx/**",
                "META-INF/*.version",
                "META-INF/*.kotlin_module",
                "META-INF/com/android/build/gradle/**",

                // kotlin-reflect metadata. Only kotlin.reflect.full reads these
                // and nothing in the app uses it, so the descriptors are dead
                // weight. Re-check if kotlin-reflect is ever added.
                "kotlin/**",
                "**/*.kotlin_builtins",
                "**/*.kotlin_metadata",

                // kotlinx-coroutines debug-agent probe table; debug tooling only.
                "DebugProbesKt.bin"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

composeCompiler {
    // Per-composable stability + recomposition reports under build/compose_compiler/.
    metricsDestination = layout.buildDirectory.dir("compose_compiler")
    reportsDestination = layout.buildDirectory.dir("compose_compiler")
}

base.archivesName.set("Permafrost-${android.defaultConfig.versionName}")

dependencies {
    // Core Android
    implementation(libs.core.ktx)
    implementation(libs.activity.ktx)

    // Not used directly. fragment 1.9.1, removed with biometric unlock, asked for 2.0.0;
    // without it core and activity ask for 1.2.0. Pinned to the version already resolved.
    implementation(libs.tracing)

    // NOTE: com.google.android.material (View-based Material Components) is
    // deliberately absent. It was only ever the parent of Theme.MetroVault, and
    // it dragged in cardview, constraintlayout, coordinatorlayout,
    // dynamicanimation, recyclerview, transition and viewpager2 — all unused by
    // a Compose-only app. Compose Material 3 (below) is a separate artifact.

    // Jetpack Compose (BOM manages all Compose artifact versions)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.compose)

    // QR Code
    implementation(libs.zxing.core)
    implementation(libs.zxing.embedded)

    // BC-UR
    implementation(libs.bcur.kotlin)

    // Coroutines
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.core)

    // Lifecycle
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.process)

    // Bitcoin
    // ACINQ's bitcoin-kmp, pinned. It brings secp256k1-kmp along as an `api` dependency; the
    // JNI binding below is what supplies the native code that library links against. The few
    // vaultovich additions Permafrost uses are carried in domain/bitcoin/carried.
    implementation(libs.bitcoin.kmp)
    implementation(kotlin("stdlib"))
    implementation(libs.secp256k1.android)

    implementation(libs.compose.ui.text)

    // Removed as unused and not needed transitively by anything else:
    //  - androidx.compose.ui:ui-tooling-preview — no @Preview in main source
    //    (add it back as debugImplementation if previews are reintroduced)
    //  - androidx.window — no WindowMetrics/WindowInfoTracker usage

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.secp256k1.jvm.test)
    testImplementation(libs.json)
    androidTestImplementation(libs.junit.ext)
    androidTestImplementation(libs.espresso.core)
}
