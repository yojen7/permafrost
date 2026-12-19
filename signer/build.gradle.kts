import io.github.yojen7.permafrost.build.BuildHostSecp256k1

// The signing core: packages signer and signer.internal, over the absorbed bitcoin-kmp
// (src/bitcoin-kmp) and libsecp256k1 with its JNI glue (src/secp256k1). The app reaches it through
// its public declarations only: Kotlin's `internal` keeps the rest out of its reach.
plugins {
    // On the classpath already with the application plugin (build.gradle.kts): no version, so no
    // plugin marker is resolved
    id("com.android.library")
}

android {
    namespace = "io.github.yojen7.permafrost.signer"
    // The app's levels (app/build.gradle.kts). The core calls no Android API.
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        minSdk = 35
        // The two names the native library reaches into the dex by
        consumerProguardFiles("consumer-rules.pro")

        // Whatever the build type or the app's minSdk, the library is built one way: optimized
        // with debug information (which packaging strips), for API level 21.
        // src/secp256k1/CMakeLists.txt refuses anything else. The glue and the modules are not
        // secp256k1-kmp 0.26.0's release, so the file is not that Maven Central library.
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
    ndkVersion = libs.versions.ndk.get()
    externalNativeBuild {
        cmake {
            path = file("src/secp256k1/CMakeLists.txt")
            version = "3.31.5"
        }
    }

    // bitcoin-kmp's Kotlin is absorbed and compiled with the core (src/bitcoin-kmp/ABSORBED.md).
    sourceSets {
        getByName("main") {
            java.srcDir("src/secp256k1/java")
            kotlin.srcDir("src/secp256k1/java")
            kotlin.srcDir("src/bitcoin-kmp/commonMain/kotlin")
        }
        // Test helpers on the core's public API, compiled into the app's tests too
        getByName("test").kotlin.srcDir("src/sharedTest/java")
    }

    // Built for arm64-v8a phones only in release; debug builds add x86_64 for the emulator.
    buildTypes {
        debug {
            ndk {
                abiFilters += listOf("arm64-v8a", "x86_64")
            }
        }
        release {
            ndk {
                abiFilters += "arm64-v8a"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// JVM unit tests, the core's and the app's, run the same native code as the app: libsecp256k1 and
// the JNI glue (src/secp256k1), built for the build machine by the same CMakeLists.txt, with the
// SDK's CMake and Ninja and the machine's C compiler. Linux only, as the build is.
// System.loadLibrary finds the library through java.library.path.
val secp256k1HostDir = layout.buildDirectory.dir("secp256k1-host")
val buildSecp256k1Host = tasks.register<BuildHostSecp256k1>("buildSecp256k1Host") {
    source.set(layout.projectDirectory.dir("src/secp256k1"))
    destination.set(secp256k1HostDir)
    jniInclude.set(File(System.getProperty("java.home"), "include"))
    val tools = androidComponents.sdkComponents.sdkDirectory.map { it.dir("cmake/3.31.5/bin") }
    cmake.set(tools.map { it.file("cmake") })
    ninja.set(tools.map { it.file("ninja") })
}
tasks.withType<Test>().configureEach {
    dependsOn(buildSecp256k1Host)
    // The tree tests walk the sources and build files: a changed, new or removed file reruns them
    inputs.dir(layout.projectDirectory.dir("src")).withPathSensitivity(PathSensitivity.RELATIVE)
    // MnemonicCodeTestsCommon also scans the app's sources
    inputs.dir(rootProject.layout.projectDirectory.dir("app/src/main")).withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files("build.gradle.kts", "consumer-rules.pro").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(rootProject.files(".gitattributes", "LICENSE-APACHE-2.0.txt", "gradle.properties"))
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(secp256k1HostDir.map { it.file("libsecp256k1-jni.so") })
        .withPathSensitivity(PathSensitivity.NAME_ONLY)
    systemProperty("java.library.path", secp256k1HostDir.get().asFile.absolutePath)
    // bitcoin-kmp's own tests (src/test/java/io/github/yojen7/permafrost/btc) read their vectors
    // from here, as in bitcoin-kmp's build.gradle.kts.
    environment("TEST_RESOURCES_PATH", layout.projectDirectory.dir("src/bitcoin-kmp/commonTest/resources").asFile.absolutePath)
}

dependencies {
    // The core's whole runtime is kotlin-stdlib, which the Kotlin plugin adds: nothing is
    // downloaded for Bitcoin.
    testImplementation(libs.junit)
    testImplementation(libs.json)
}
