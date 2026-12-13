# libsecp256k1-jni.so: Bitcoin Core's libsecp256k1 (libsecp256k1/, the unmodified tree of commit
# a0e2e23a71bf2aaae910f81cb2bd8aa0ae49d544) and the JNI glue that binds it to
# fr.acinq.secp256k1.Secp256k1CFunctions (jni/), from secp256k1-kmp 0.26.0.
#
# This file stands in for three of secp256k1-kmp's: native/build.gradle.kts (the options),
# native/build-android.sh (libsecp256k1 as a static library, for API level 21, in its own default
# build type, RelWithDebInfo) and jni/android/src/main/CMakeLists.txt (the glue, linked with it
# into one shared library). Built this way with NDK 30.0.16248370, from secp256k1-kmp's glue as
# released and with the modules it builds, the library is the file in secp256k1-kmp-jni-android
# 0.26.0 on Maven Central but for the linker's build id. libsecp256k1-jni.sha256 pins what the
# build must make, and its history has each change since that first build.
#
# Without the Android toolchain file the same two sources make the library for the build machine,
# which JVM unit tests load (the buildSecp256k1Host task in app/build.gradle.kts, standing in for
# secp256k1-kmp's native/build.sh and jni/jvm/build.sh). PF_JNI_INCLUDE is then the include
# directory of a JDK, for jni.h.

cmake_minimum_required(VERSION 3.10.0)

project(secp256k1jni)

if(ANDROID)
    # Whatever the app's build type or minSdk, the library is built one way (app/build.gradle.kts).
    if(NOT CMAKE_BUILD_TYPE STREQUAL "RelWithDebInfo")
        message(FATAL_ERROR "libsecp256k1-jni is built as RelWithDebInfo only, not \"${CMAKE_BUILD_TYPE}\"")
    endif()
    if(NOT ANDROID_PLATFORM_LEVEL EQUAL 21)
        message(FATAL_ERROR "libsecp256k1-jni is built for API level 21 only, not \"${ANDROID_PLATFORM_LEVEL}\"")
    endif()
else()
    if(NOT PF_JNI_INCLUDE OR NOT EXISTS "${PF_JNI_INCLUDE}/jni.h")
        message(FATAL_ERROR "PF_JNI_INCLUDE must be a JDK's include directory, not \"${PF_JNI_INCLUDE}\"")
    endif()
    if(NOT CMAKE_BUILD_TYPE)
        set(CMAKE_BUILD_TYPE RelWithDebInfo)
    endif()
    # A static libsecp256k1 that goes into a shared library (the Android toolchain file sets this itself)
    set(CMAKE_POSITION_INDEPENDENT_CODE ON)
endif()

# secp256k1-kmp's options (CMAKE_DEFAULT_OPTS in its native/build.gradle.kts), but for the modules:
# Permafrost builds only the ones its signer uses. Turning a module off is a build option of
# libsecp256k1; none of its files is changed.
#  - ElligatorSwift and silent payments: off. The JNI glue never bound them; they were in the
#    library because libsecp256k1 builds them by default.
#  - ECDH: off. Nothing in the app derives a shared secret.
#  - recovery (a public key from an ECDSA signature): off. Nothing in the app recovers a key.
#  - MuSig: off. Permafrost signs for single-signature wallets only.
#  - Schnorr signatures, and extrakeys (x-only keys and keypairs) which only they and MuSig used:
#    off. Permafrost refuses Taproot inputs before anything is signed (SignPolicy), so no BIP-340
#    signature is ever made or checked.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_ECDH OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_MUSIG OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_RECOVERY OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_SCHNORRSIG OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_EXTRAKEYS OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_ELLSWIFT OFF CACHE BOOL "" FORCE)
set(SECP256K1_ENABLE_MODULE_SILENTPAYMENTS OFF CACHE BOOL "" FORCE)
set(SECP256K1_BUILD_BENCHMARK OFF CACHE BOOL "" FORCE)
set(SECP256K1_BUILD_CTIME_TESTS OFF CACHE BOOL "" FORCE)
set(SECP256K1_BUILD_EXHAUSTIVE_TESTS OFF CACHE BOOL "" FORCE)
set(SECP256K1_BUILD_TESTS OFF CACHE BOOL "" FORCE)

# libsecp256k1's own build file, unchanged, makes the static library "secp256k1".
add_subdirectory(libsecp256k1 EXCLUDE_FROM_ALL)

add_library( secp256k1-jni SHARED
    ${CMAKE_CURRENT_LIST_DIR}/jni/fr_acinq_secp256k1_Secp256k1CFunctions.c
)

# The glue includes "include/secp256k1.h" and the like, from libsecp256k1's root, and its own
# javac -h header.
target_include_directories( secp256k1-jni
    PUBLIC ${CMAKE_CURRENT_LIST_DIR}/libsecp256k1
    PUBLIC ${CMAKE_CURRENT_LIST_DIR}/jni
)

if(NOT ANDROID)
    target_include_directories( secp256k1-jni
        PRIVATE ${PF_JNI_INCLUDE}
        PRIVATE ${PF_JNI_INCLUDE}/linux
    )
endif()

# The glue is told which modules are not there: its JNI functions for them throw (MODULE_NOT_BUILT).
foreach(module ECDH RECOVERY MUSIG SCHNORRSIG)
    if(NOT SECP256K1_ENABLE_MODULE_${module})
        target_compile_definitions( secp256k1-jni PRIVATE PF_SECP256K1_NO_${module}=1 )
    endif()
endforeach()

target_link_libraries( secp256k1-jni
    secp256k1
)
