import io.github.yojen7.permafrost.build.ReleaseSigningAction
import io.github.yojen7.permafrost.build.VerifyReviewedBlobs
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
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
    namespace = "io.github.yojen7.permafrost"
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

        // Shown on the About screen (core/util/BuildVerification.kt)
        buildConfigField("String", "SOURCE_COMMIT", "\"$sourceCommit\"")
        buildConfigField("String", "SOURCE_COMMIT_DATE", "\"$sourceCommitDate\"")
        buildConfigField("String", "SOURCE_TREE", "\"$sourceTree\"")
        buildConfigField("String", "BITCOIN_KMP_VERSION", "\"${libs.versions.bitcoin.kmp.get()}\"")
        buildConfigField("String", "SECP256K1_KMP_VERSION", "\"${libs.versions.secp256k1.get()}\"")

        // The native library is built the way ACINQ built the one in secp256k1-kmp-jni-android
        // 0.26.0, whatever the build type or the app's minSdk, so that it comes out the same
        // file as theirs but for the linker's build id: optimized with debug information
        // (which packaging strips), for API level 21. src/secp256k1/CMakeLists.txt refuses
        // anything else.
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_PLATFORM=android-21",
                    "-DCMAKE_SYSTEM_VERSION=21",
                    "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
                )
            }
        }
    }

    // libsecp256k1 and its JNI glue (src/secp256k1), built here from source with the NDK and
    // CMake versions secp256k1-kmp 0.26.0 names (its gradle/libs.versions.toml).
    ndkVersion = "30.0.16248370"
    externalNativeBuild {
        cmake {
            path = file("src/secp256k1/CMakeLists.txt")
            version = "3.31.5"
        }
    }

    // bitcoin-kmp's Kotlin is absorbed and compiled with the app (ABSORBED.md).
    sourceSets {
        getByName("main") {
            java.srcDir("src/secp256k1/java")
            kotlin.srcDir("src/secp256k1/java")
            kotlin.srcDir("src/bitcoin-kmp/commonMain/kotlin")
        }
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
        // Native code (libsecp256k1 and its JNI glue, src/secp256k1) is built for arm64-v8a
        // phones only in release; debug builds add x86_64 for the emulator.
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
        buildConfig = true
    }

    // English-only app: no resource of another language is packaged.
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

                "META-INF/*.version",
                "META-INF/*.kotlin_module",
                "META-INF/com/android/build/gradle/**",

                // kotlin-reflect metadata. Only kotlin.reflect.full reads these
                // and nothing in the app uses it, so the descriptors are dead
                // weight. Re-check if kotlin-reflect is ever added.
                "kotlin/**",
                "**/*.kotlin_builtins",
                "**/*.kotlin_metadata"
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

base.archivesName.set("Permafrost-${android.defaultConfig.versionName}")

// JVM unit tests run the same native code as the app: libsecp256k1 and the JNI glue
// (src/secp256k1), built for the build machine by the same CMakeLists.txt, with the SDK's CMake
// and Ninja and the machine's C compiler. Linux only, as the build is. System.loadLibrary finds
// the library through java.library.path.
val secp256k1HostDir = layout.buildDirectory.dir("secp256k1-host")
val buildSecp256k1Host = tasks.register<Exec>("buildSecp256k1Host") {
    val source = layout.projectDirectory.dir("src/secp256k1")
    inputs.file(source.file("CMakeLists.txt"))
    inputs.dir(source.dir("jni"))
    inputs.dir(source.dir("libsecp256k1"))
    outputs.dir(secp256k1HostDir)
    val cmakeBin = androidComponents.sdkComponents.sdkDirectory.map { it.dir("cmake/3.31.5/bin").asFile.absolutePath }
    val jniInclude = File(System.getProperty("java.home"), "include").absolutePath
    val sourcePath = source.asFile.absolutePath
    val buildPath = secp256k1HostDir.map { it.asFile.absolutePath }
    executable = "sh"
    argumentProviders.add(CommandLineArgumentProvider {
        val cmake = "${cmakeBin.get()}/cmake"
        listOf(
            "-c",
            "set -e; '$cmake' -S '$sourcePath' -B '${buildPath.get()}' -G Ninja " +
                "-DCMAKE_MAKE_PROGRAM='${cmakeBin.get()}/ninja' -DCMAKE_C_COMPILER=cc " +
                "-DPF_JNI_INCLUDE='$jniInclude' -DCMAKE_LIBRARY_OUTPUT_DIRECTORY='${buildPath.get()}'; " +
                "'$cmake' --build '${buildPath.get()}' --target secp256k1-jni",
        )
    })
}
val bitcoinKmpTestsNotBuilt = providers.fileContents(layout.projectDirectory.file("src/test/bitcoin-kmp-not-built.tsv")).asText.map { text ->
    text.lines().filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
        val (_, className, method) = line.split('\t')
        "$className.$method"
    }
}
tasks.withType<Test>().configureEach {
    dependsOn(buildSecp256k1Host)
    systemProperty("java.library.path", secp256k1HostDir.get().asFile.absolutePath)
    // bitcoin-kmp's own tests (src/test/java/io/github/yojen7/permafrost/btc) read their vectors from here, as
    // in bitcoin-kmp's build.gradle.kts.
    environment("TEST_RESOURCES_PATH", layout.projectDirectory.dir("src/bitcoin-kmp/commonTest/resources").asFile.absolutePath)
    // Those of them that reach a libsecp256k1 module Permafrost does not build are listed in
    // src/test/bitcoin-kmp-not-built.tsv. They are not run as ordinary tests:
    // BitcoinKmpModulesNotBuiltTest runs each one and requires the outcome the list gives it.
    bitcoinKmpTestsNotBuilt.get().forEach { filter.excludeTestsMatching(it) }
}

// org.jetbrains:annotations (@NotNull and the like) is asked for by kotlin-stdlib's POM.
// Nothing reads those annotations when the app runs, and R8 kept no
// class of the jar, so it is taken off every runtime classpath (the APK's and the unit tests');
// the compile classpaths keep it.
configurations.configureEach {
    if (name.endsWith("RuntimeClasspath")) {
        exclude(group = "org.jetbrains", module = "annotations")
    }
}

dependencies {
    // The app is written against the platform alone: no AndroidX, Compose or Material library.

    // Bitcoin: no library is downloaded. ACINQ's bitcoin-kmp is compiled from src/bitcoin-kmp,
    // the wrapper it calls (io.github.yojen7.permafrost.secp256k1) from src/secp256k1/java, and the native code
    // from src/secp256k1 by CMake. The few vaultovich additions Permafrost uses are carried in
    // domain/bitcoin/carried.
    implementation(kotlin("stdlib"))

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

// Release signing stays empty at configuration time when neither keystore.properties nor
// KEYSTORE_PATH is set, so a unit-test run still configures. The package itself refuses an
// incomplete store: a missing file or a blank password, alias, or key password.
val releaseStoreFile = android.signingConfigs.getByName("release").storeFile
val releaseStorePassword = android.signingConfigs.getByName("release").storePassword
val releaseKeyAlias = android.signingConfigs.getByName("release").keyAlias
val releaseKeyPassword = android.signingConfigs.getByName("release").keyPassword
tasks.configureEach {
    if (name == "packageRelease" || name == "assembleRelease") {
        doFirst(ReleaseSigningAction(
            releaseStoreFile?.absolutePath ?: "",
            releaseStorePassword ?: "",
            releaseKeyAlias ?: "",
            releaseKeyPassword ?: "",
        ))
    }
}

val reviewedBlobFile = layout.projectDirectory.file("src/bitcoin-kmp-reviewed-blobs.txt")
val reviewedBlobRows = providers.fileContents(reviewedBlobFile).asText.map { text ->
    text.split('\n').map { it.trim().substringBefore('#').trim() }.filter { it.isNotEmpty() }.map { line ->
        val parts = line.split(Regex("\\s+"), limit = 2)
        if (parts.size != 2 || !Regex("[0-9a-f]{40}").matches(parts[0])) {
            throw GradleException("reviewed blob line must be a 40-hex git blob and a path: $line")
        }
        parts[1] to parts[0]
    }
}
val reviewedBlobMap = reviewedBlobRows.get().toMap()
val verifyReviewedBlobs = tasks.register<VerifyReviewedBlobs>("verifyReviewedBlobs") {
    root.set(layout.projectDirectory)
    expectedBlobs.set(reviewedBlobMap)
    inputs.file(reviewedBlobFile)
    inputs.files(reviewedBlobMap.keys.map { layout.projectDirectory.file(it) })
}

val nativePin = layout.projectDirectory.file("src/secp256k1/libsecp256k1-jni.sha256")
val gnuBuildId = layout.projectDirectory.file("gnu-build-id.py")

fun registerPackagedNativePin(variant: String, abis: List<String>) {
    val cap = variant.replaceFirstChar { it.uppercaseChar() }
    val apkDir = layout.buildDirectory.dir("outputs/apk/$variant")
    val verify = tasks.register<Exec>("verify${cap}NativeLibrary") {
        dependsOn("package$cap")
        inputs.file(nativePin)
        inputs.file(gnuBuildId)
        inputs.dir(apkDir)
        executable = "python3"
        args(
            listOf(
                "-I",
                gnuBuildId.asFile.absolutePath,
                "check",
                apkDir.get().asFile.absolutePath,
                nativePin.asFile.absolutePath,
            ) + abis,
        )
    }
    tasks.matching { it.name == "assemble$cap" }.configureEach {
        dependsOn(verify)
    }
}

registerPackagedNativePin("release", listOf("arm64-v8a"))
registerPackagedNativePin("debug", listOf("arm64-v8a", "x86_64"))
tasks.matching { it.name == "assembleRelease" || it.name == "assembleDebug" }.configureEach {
    dependsOn(verifyReviewedBlobs)
}
