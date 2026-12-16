import io.github.yojen7.permafrost.build.ReleaseSigningAction
import io.github.yojen7.permafrost.build.VerifyReleaseJniMethods
import io.github.yojen7.permafrost.build.VerifyReleaseProvenance
import io.github.yojen7.permafrost.build.VerifyReviewedBlobs
import io.github.yojen7.permafrost.build.VerifyToolchainDigests
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val targetSdkValue = 37
val minSdkValue = 35

/**
 * Debug builds stamp the About screen from `-Ppermafrost.sourceCommit`, `sourceCommitDate`
 * (UTC, yyyy-MM-ddTHH:mm:ssZ) and `sourceTree` (clean or dirty), or "unknown" when a flag is
 * absent. A value of another shape stops the build.
 *
 * A release task (a task whose name contains "Release", or `build` / `assemble`) does not trust
 * those flags. It stamps git HEAD, that commit's committer date in UTC, and a clean tree. A
 * supplied value other than unknown must match git. Unknown is not stamped on the release.
 * The offline release check rewrites both `mavenCentral()` calls in settings.gradle.kts to
 * `mavenLocal(); mavenCentral()` and marks `gradlew` executable before Gradle runs. Those two
 * diffs, the second only when the file bytes are unchanged, are still a clean release tree.
 * Untracked files under app/.cxx and app/.externalNativeBuild are this build's native output.
 * Any other change, including any other untracked file, fails the release.
 */
val commitShape = Regex("[0-9a-f]{40}")
val dateShape = Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z""")
val treeShape = Regex("clean|dirty")

fun suppliedSource(name: String, shape: Regex): String {
    val value = providers.gradleProperty("permafrost.$name").getOrElse("unknown")
    if (value != "unknown" && !shape.matches(value)) {
        throw GradleException("permafrost.$name must match ${shape.pattern} or be unknown, not \"$value\"")
    }
    return value
}

val suppliedCommit = suppliedSource("sourceCommit", commitShape)
val suppliedDate = suppliedSource("sourceCommitDate", dateShape)
val suppliedTree = suppliedSource("sourceTree", treeShape)

fun releaseTaskRequested(): Boolean {
    return gradle.startParameter.taskNames.any { task ->
        val leaf = task.substringAfterLast(":")
        leaf.contains("Release") || leaf == "build" || leaf == "assemble"
    }
}

fun gitText(vararg args: String): Provider<String> {
    return providers.exec {
        commandLine(listOf("git", *args))
        workingDir(rootProject.projectDir)
        environment("TZ", "UTC")
    }.standardOutput.asText
}

fun releaseTreeIsClean(
    status: String,
    headSettings: String,
    workSettings: String,
    modeOnlyPaths: Set<String>,
): Boolean {
    val lines = status.replace("\r\n", "\n").trimEnd('\n').lines().filter { it.isNotEmpty() }
    if (lines.isEmpty()) return true
    val offlineAdapter = headSettings.replace("\r\n", "\n").replace("mavenCentral()", "mavenLocal(); mavenCentral()")
    val settingsMatch = workSettings.replace("\r\n", "\n").trimEnd('\n') == offlineAdapter.trimEnd('\n')
    for (line in lines) {
        if (line == " M settings.gradle.kts") {
            if (!settingsMatch) return false
        } else if (line == " M gradlew") {
            if ("gradlew" !in modeOnlyPaths) return false
        } else if (line == "?? app/.cxx" || line.startsWith("?? app/.cxx/") ||
            line == "?? app/.externalNativeBuild" || line.startsWith("?? app/.externalNativeBuild/")
        ) {
            continue
        } else {
            return false
        }
    }
    return true
}

fun gitBlobMatchesHead(path: String, headBlob: String, workBlob: String): Boolean =
    path == "gradlew" && headBlob == workBlob

val releaseProvenance: Triple<String, String, String> = if (releaseTaskRequested()) {
    val head = gitText("rev-parse", "HEAD").get().trim()
    val date = gitText("log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M:%SZ").get().trim()
    val status = gitText("status", "--porcelain", "--untracked-files=all").get()
    val headSettings = gitText("show", "HEAD:settings.gradle.kts").get()
    val workSettings = rootProject.file("settings.gradle.kts").readText()
    val modeOnly = if (gitBlobMatchesHead(
            "gradlew",
            gitText("rev-parse", "HEAD:gradlew").get().trim(),
            gitText("hash-object", "--", "gradlew").get().trim(),
        )
    ) setOf("gradlew") else emptySet()
    if (!commitShape.matches(head)) throw GradleException("git HEAD is not a 40-hex commit: $head")
    if (!dateShape.matches(date)) throw GradleException("git commit date is not UTC yyyy-MM-ddTHH:mm:ssZ: $date")
    if (!releaseTreeIsClean(status, headSettings, workSettings, modeOnly)) {
        throw GradleException("release requires a clean tree; git status:\n$status")
    }
    if (suppliedCommit != "unknown" && suppliedCommit != head) {
        throw GradleException("permafrost.sourceCommit $suppliedCommit does not match git HEAD $head")
    }
    if (suppliedDate != "unknown" && suppliedDate != date) {
        throw GradleException("permafrost.sourceCommitDate $suppliedDate does not match git $date")
    }
    if (suppliedTree != "unknown" && suppliedTree != "clean") {
        throw GradleException("permafrost.sourceTree must be clean for a release, not \"$suppliedTree\"")
    }
    Triple(head, date, "clean")
} else {
    Triple(suppliedCommit, suppliedDate, suppliedTree)
}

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

        // Shown on the About screen (core/util/BuildVerification.kt). The source commit, date and
        // tree are set on each build type: debug keeps the caller's flags, release uses git.
        buildConfigField("String", "BITCOIN_KMP_VERSION", "\"${libs.versions.bitcoin.kmp.get()}\"")
        buildConfigField("String", "SECP256K1_KMP_VERSION", "\"${libs.versions.secp256k1.get()}\"")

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
            buildConfigField("String", "SOURCE_COMMIT", "\"$suppliedCommit\"")
            buildConfigField("String", "SOURCE_COMMIT_DATE", "\"$suppliedDate\"")
            buildConfigField("String", "SOURCE_TREE", "\"$suppliedTree\"")
        }
        release {
            ndk {
                abiFilters += "arm64-v8a"
            }
            buildConfigField("String", "SOURCE_COMMIT", "\"${releaseProvenance.first}\"")
            buildConfigField("String", "SOURCE_COMMIT_DATE", "\"${releaseProvenance.second}\"")
            buildConfigField("String", "SOURCE_TREE", "\"${releaseProvenance.third}\"")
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
val toolchainDigests = layout.projectDirectory.file("toolchain-digests.sha256")
val verifyToolchainDigests = tasks.register<VerifyToolchainDigests>("verifyToolchainDigests") {
    pin.set(toolchainDigests)
}
tasks.matching { it.name == "assembleRelease" || it.name == "assembleDebug" }.configureEach {
    dependsOn(verifyReviewedBlobs)
    dependsOn(verifyToolchainDigests)
}
// F-047. assembleRelease packages the APK, then this task fails if R8 dropped a native
// method of Secp256k1CFunctions. Debug unit tests do not build the release APK.
val verifyReleaseJniMethods = tasks.register<VerifyReleaseJniMethods>("verifyReleaseJniMethods") {
    dependsOn("packageRelease")
    apk.set(layout.buildDirectory.file("outputs/apk/release/Permafrost-${android.defaultConfig.versionName}-release.apk"))
    jniSource.set(layout.projectDirectory.file("src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1CFunctions.java"))
}
tasks.matching { it.name == "assembleRelease" }.configureEach {
    dependsOn(verifyReleaseJniMethods)
}
if (!rootProject.file("gradle.properties").readText().contains("org.gradle.java.installations.auto-download=false")) {
    throw GradleException("org.gradle.java.installations.auto-download must be false")
}

tasks.register<VerifyReleaseProvenance>("verifyReleaseProvenance") {
    repo.set(rootProject.layout.projectDirectory)
    stampedCommit.set(releaseProvenance.first)
    stampedDate.set(releaseProvenance.second)
    stampedTree.set(releaseProvenance.third)
}
tasks.matching { it.name == "assembleRelease" || it.name == "packageRelease" }.configureEach {
    dependsOn("verifyReleaseProvenance")
}
