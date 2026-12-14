import java.io.FileInputStream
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

    // secp256k1-kmp's Kotlin and Java, absorbed: compiled with the app, in its own source root.
    // bitcoin-kmp's Kotlin, vendored unmodified (BitcoinKmpTreeTest): compiled with the app, from
    // the two source roots its JVM artifact is made of.
    sourceSets {
        getByName("main") {
            java.srcDir("src/secp256k1/java")
            kotlin.srcDir("src/secp256k1/java")
            kotlin.srcDir("src/bitcoin-kmp/commonMain/kotlin")
            kotlin.srcDir("src/bitcoin-kmp/jvmMain/kotlin")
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

// bitcoin-kmp is a multiplatform library: its commonMain declares four things with `expect`
// (crypto/Digest.kt: Sha1, Sha256, Sha512; crypto/Pbkdf2.kt: Pbkdf2) and its jvmMain gives their
// `actual`s (Digest.jvm.kt, pbkdf2.jvm.kt). The compiler takes an `expect` and its `actual` only
// in separate parts ("fragments") of one compilation, the later refining the earlier, which is
// how the Kotlin multiplatform plugin compiles the library's own JVM artifact. So the app's
// compilation names three fragments, and every Kotlin source file goes to one of them:
//   secp256k1         the absorbed wrapper bitcoin-kmp calls (src/secp256k1/java)
//   bitcoinKmpCommon  bitcoin-kmp's commonMain; refines secp256k1
//   app               everything else: bitcoin-kmp's jvmMain and the app; refines bitcoinKmpCommon
// No vendored file is changed for this. -Xexpect-actual-classes is the one compiler option
// bitcoin-kmp's own build passes (its build.gradle.kts): it accepts the `expect object`.
// The unit tests' compilation has no `expect` and stays as it was.
val secp256k1Sources = layout.projectDirectory.dir("src/secp256k1/java").asFile
val bitcoinKmpCommonSources = layout.projectDirectory.dir("src/bitcoin-kmp/commonMain/kotlin").asFile
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    if (name.contains("Test")) return@configureEach
    val kotlinSources = sources
    val secp256k1Root = secp256k1Sources
    val commonRoot = bitcoinKmpCommonSources
    compilerOptions.freeCompilerArgs.addAll(
        "-Xmulti-platform",
        "-Xexpect-actual-classes",
        "-Xfragments=secp256k1,bitcoinKmpCommon,app",
        "-Xfragment-refines=bitcoinKmpCommon:secp256k1,app:bitcoinKmpCommon",
    )
    compilerOptions.freeCompilerArgs.add(
        kotlinSources.elements.map { files ->
            val assigned = files.map { it.asFile }.filter { it.extension == "kt" }.sorted().map { file ->
                val fragment = when {
                    file.startsWith(secp256k1Root) -> "secp256k1"
                    file.startsWith(commonRoot) -> "bitcoinKmpCommon"
                    else -> "app"
                }
                "$fragment:${file.absolutePath}"
            }
            "-Xfragment-sources=" + assigned.joinToString(",")
        }
    )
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
    // bitcoin-kmp's own tests (src/test/java/fr/acinq/bitcoin) read their vectors from here, as
    // in bitcoin-kmp's build.gradle.kts.
    environment("TEST_RESOURCES_PATH", layout.projectDirectory.dir("src/bitcoin-kmp/commonTest/resources").asFile.absolutePath)
    // Those of them that reach a libsecp256k1 module Permafrost does not build are listed in
    // src/test/bitcoin-kmp-not-built.tsv. They are not run as ordinary tests:
    // BitcoinKmpModulesNotBuiltTest runs each one and requires the outcome the list gives it.
    bitcoinKmpTestsNotBuilt.get().forEach { filter.excludeTestsMatching(it) }
}

// org.jetbrains:annotations (@NotNull and the like) is asked for by kotlin-stdlib's and
// kotlinx-coroutines' POMs. Nothing reads those annotations when the app runs, and R8 kept no
// class of the jar, so it is taken off every runtime classpath (the APK's and the unit tests');
// the compile classpaths keep it.
configurations.configureEach {
    if (name.endsWith("RuntimeClasspath")) {
        exclude(group = "org.jetbrains", module = "annotations")
    }
}

dependencies {
    // The app is written against the platform alone: no AndroidX, Compose or Material library.

    // Coroutines; the android artifact is what gives Dispatchers.Main
    implementation(libs.coroutines.android)
    implementation(libs.coroutines.core)

    // Bitcoin: no library is downloaded. ACINQ's bitcoin-kmp is compiled from src/bitcoin-kmp,
    // the wrapper it calls (fr.acinq.secp256k1) from src/secp256k1/java, and the native code
    // from src/secp256k1 by CMake. The few vaultovich additions Permafrost uses are carried in
    // domain/bitcoin/carried.
    implementation(kotlin("stdlib"))

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
