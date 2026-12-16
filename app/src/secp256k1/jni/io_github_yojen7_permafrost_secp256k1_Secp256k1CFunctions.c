/*
 * secp256k1-kmp 0.26.0's JNI glue (jni/c/src, commit 9f6c8564), Apache License 2.0.
 * Modified for Permafrost by yojen7, 2026: every copy of a secret this file makes (a secret key,
 * a tweak, a context seed or nonce data) is wiped with wipe() before the function returns, on the
 * error paths too. Only the native functions the app reaches remain; the Kotlin wrapper fails
 * closed for every other operation. One function more, secp256k1_context_randomize, which
 * Secp256k1Context calls once on the context it creates.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef WIN32
#define SECP256K1_STATIC // needed on windows when linking to a static version of secp256k1
#endif
#include "io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions.h"
#include "include/secp256k1.h"

/*
 * Installed on every context we create. The header says a callback that returns leaves the
 * API's return value and output arguments undefined, and the same call may invoke it again.
 * This one does what the library's own default does: write the message and abort, so control
 * never returns into libsecp256k1.
 */
static void JNI_IllegalArgumentCallback(const char* message, void* data)
{
    (void)data;
    fprintf(stderr, "[libsecp256k1] illegal argument: %s\n", message);
    abort();
}

static void JNI_ThrowByName(JNIEnv* penv, const char* name, const char* msg)
{
    jclass cls = (*penv)->FindClass(penv, name);
    if (cls != NULL) {
        (*penv)->ThrowNew(penv, cls, msg);
        (*penv)->DeleteLocalRef(penv, cls);
    }
}

static void JNI_ThrowSecp256k1(JNIEnv* penv, const char* msg)
{
    JNI_ThrowByName(penv, "io/github/yojen7/permafrost/secp256k1/Secp256k1Exception", msg);
}

static void JNI_ThrowNull(JNIEnv* penv, const char* name)
{
    char msg[128];
    snprintf(msg, sizeof(msg), "%s cannot be null", name);
    JNI_ThrowSecp256k1(penv, msg);
}

static void JNI_ThrowSize(JNIEnv* penv, const char* name, int size)
{
    char msg[128];
    snprintf(msg, sizeof(msg), "%s must be %d bytes", name, size);
    JNI_ThrowSecp256k1(penv, msg);
}

#define CHECKRESULT(errorcheck, message)                                             \
    {                                                                                \
        if (errorcheck) {                                                            \
            JNI_ThrowByName(penv, "io/github/yojen7/permafrost/secp256k1/Secp256k1Exception", message); \
            return 0;                                                                \
        }                                                                            \
    }

#define CHECKRESULT1(errorcheck, message, dosomething)                               \
    {                                                                                \
        if (errorcheck) {                                                            \
            dosomething;                                                             \
            JNI_ThrowByName(penv, "io/github/yojen7/permafrost/secp256k1/Secp256k1Exception", message); \
            return 0;                                                                \
        }                                                                            \
    }

/*
 * Overwrites memory that held a secret with zeros, so that it doesn't stay on the stack after the
 * call. A plain memset of a buffer that is never read again is a dead store, which a compiler may
 * remove; this one it can't. The method is libsecp256k1's own (secp256k1_memzero_explicit in its
 * src/util.h, which is not part of its API): after the memset, an empty assembly statement that
 * is declared to read memory through the pointer, so the compiler must assume the zeros are used;
 * without GCC's or Clang's inline assembly, a call through a volatile function pointer, which it
 * can't see through.
 */
static void wipe(void* ptr, size_t len)
{
#if defined(__GNUC__)
    memset(ptr, 0, len);
    __asm__ __volatile__("" : : "r"(ptr) : "memory");
#else
    void* (*volatile const volatile_memset)(void*, int, size_t) = memset;
    volatile_memset(ptr, 0, len);
#endif
}

/* Buffers are `unsigned char` everywhere below: the jbyte <-> unsigned char conversion
 * is confined to get_bytes() and copy_bytes_to_java(), the two JNI boundary helpers. */
static inline jbyteArray copy_bytes_to_java(JNIEnv* penv, const unsigned char* from, size_t size)
{
    jbyteArray dest = (*penv)->NewByteArray(penv, (jsize)size);
    /* NewByteArray already left an exception pending. CHECKRESULT would call FindClass, which
       the JNI spec leaves undefined while an exception is pending, so return the null array. */
    if (dest == NULL) {
        return NULL;
    }
    (*penv)->SetByteArrayRegion(penv, dest, 0, (jsize)size, (const jbyte*)from);
    return dest;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_context_create
 * Signature: (I)J
 */
JNIEXPORT jlong JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1context_1create(JNIEnv* penv, jclass clazz, jint flags)
{
    secp256k1_context* ctx = secp256k1_context_create(flags);
    if (ctx != NULL) {
        /* secp256k1_context_set_illegal_callback needs exclusive access to the context, so it must
           be done here, before the context is returned and can be shared between threads. */
        secp256k1_context_set_illegal_callback(ctx, JNI_IllegalArgumentCallback, NULL);
    }
    return (jlong)ctx;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_context_destroy
 * Signature: (J)V
 */
JNIEXPORT void JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1context_1destroy(JNIEnv* penv, jclass clazz, jlong ctx)
{
    if (ctx != 0) {
        secp256k1_context_destroy((secp256k1_context*)ctx);
    }
}

/* The get_xxx() helpers below all return 1 on success, and on failure throw a
 * Secp256k1Exception describing what was wrong with the argument and return 0.
 * They must not be called when an exception is already pending: callers are
 * expected to return as soon as one of them fails. */
static inline int get_bytes(JNIEnv* penv, jbyteArray jbytes, size_t size, unsigned char* bytes, const char* name)
{
    if (jbytes == NULL) {
        JNI_ThrowNull(penv, name);
        return 0;
    }
    if ((*penv)->GetArrayLength(penv, jbytes) != (jsize)size) {
        JNI_ThrowSize(penv, name, (int)size);
        return 0;
    }
    (*penv)->GetByteArrayRegion(penv, jbytes, 0, (jsize)size, (jbyte*)bytes);
    return 1;
}

static inline int get_bytes32(JNIEnv* penv, jbyteArray jbytes, unsigned char* bytes, const char* name)
{
    return get_bytes(penv, jbytes, 32, bytes, name);
}

static inline int get_pubkey(JNIEnv* penv, const secp256k1_context* ctx, jbyteArray jpubkey, secp256k1_pubkey* pubkey)
{
    jsize size;
    unsigned char pubkeyBytes[65];

    if (jpubkey == NULL) {
        JNI_ThrowNull(penv, "public key");
        return 0;
    }
    size = (*penv)->GetArrayLength(penv, jpubkey);
    if ((size != 33) && (size != 65)) {
        JNI_ThrowSecp256k1(penv, "public key must be 33 or 65 bytes");
        return 0;
    }
    (*penv)->GetByteArrayRegion(penv, jpubkey, 0, size, (jbyte*)pubkeyBytes);
    if (!secp256k1_ec_pubkey_parse(ctx, pubkey, pubkeyBytes, (size_t)size)) {
        JNI_ThrowSecp256k1(penv, "secp256k1_ec_pubkey_parse failed");
        return 0;
    }
    return 1;
}

static inline int get_signature(JNIEnv* penv, const secp256k1_context* ctx, jbyteArray jsig, secp256k1_ecdsa_signature* sig, const char* name)
{
    unsigned char buffer[64];

    if (!get_bytes(penv, jsig, 64, buffer, name)) return 0;
    if (!secp256k1_ecdsa_signature_parse_compact(ctx, sig, buffer)) {
        JNI_ThrowSecp256k1(penv, "secp256k1_ecdsa_signature_parse_compact failed");
        return 0;
    }
    return 1;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_context_randomize
 * Signature: (J[B)I
 *
 * Blinds the context with the caller's 32 random bytes (secp256k1_context_randomize). It needs
 * exclusive access to the context, like secp256k1_context_set_illegal_callback above: the caller
 * runs it before the context is shared. Returns libsecp256k1's result, 1 or 0.
 */
JNIEXPORT jint JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1context_1randomize(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jseed32)
{
    secp256k1_context* ctx = (secp256k1_context*)jctx;
    unsigned char seed32[32];
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_bytes32(penv, jseed32, seed32, "seed")) {
        wipe(seed32, sizeof(seed32));
        return 0;
    }
    result = secp256k1_context_randomize(ctx, seed32);
    wipe(seed32, sizeof(seed32));
    return result;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ec_seckey_verify
 * Signature: (J[B)I
 */
JNIEXPORT jint JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ec_1seckey_1verify(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jseckey)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char seckey[32];
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_bytes32(penv, jseckey, seckey, "secret key")) {
        wipe(seckey, sizeof(seckey));
        return 0;
    }
    result = secp256k1_ec_seckey_verify(ctx, seckey);
    wipe(seckey, sizeof(seckey));
    return result;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ec_pubkey_parse
 * Signature: (J[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ec_1pubkey_1parse(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jpubkey)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    secp256k1_pubkey pubkey;
    unsigned char pubkeyBytes[65];
    size_t size;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_pubkey(penv, ctx, jpubkey, &pubkey)) return NULL;
    size = 65;
    result = secp256k1_ec_pubkey_serialize(ctx, pubkeyBytes, &size, &pubkey, SECP256K1_EC_UNCOMPRESSED);
    CHECKRESULT(!result, "secp256k1_ec_pubkey_serialize failed");

    return copy_bytes_to_java(penv, pubkeyBytes, 65);
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ec_pubkey_create
 * Signature: (J[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ec_1pubkey_1create(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jseckey)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char seckey[32], pubkey[65];
    secp256k1_pubkey pub;
    int result = 0;
    size_t len;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_bytes32(penv, jseckey, seckey, "secret key")) {
        wipe(seckey, sizeof(seckey));
        return NULL;
    }
    result = secp256k1_ec_pubkey_create(ctx, &pub, seckey);
    wipe(seckey, sizeof(seckey));
    CHECKRESULT(!result, "secp256k1_ec_pubkey_create failed");

    len = 65;
    result = secp256k1_ec_pubkey_serialize(ctx, pubkey, &len, &pub, SECP256K1_EC_UNCOMPRESSED);
    CHECKRESULT(!result, "secp256k1_ec_pubkey_serialize failed");

    return copy_bytes_to_java(penv, pubkey, 65);
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ecdsa_sign
 * Signature: (J[B[B[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ecdsa_1sign(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jmsg, jbyteArray jseckey, jbyteArray jndata)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char seckey[32], msg[32], ndata[32], sig[64];
    secp256k1_ecdsa_signature signature;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_bytes32(penv, jmsg, msg, "message")) return NULL;
    if (jndata != NULL) {
        if (!get_bytes32(penv, jndata, ndata, "auxiliary data")) {
            wipe(ndata, sizeof(ndata));
            return NULL;
        }
    }
    if (!get_bytes32(penv, jseckey, seckey, "secret key")) {
        wipe(seckey, sizeof(seckey));
        wipe(ndata, sizeof(ndata));
        return NULL;
    }

    result = secp256k1_ecdsa_sign(ctx, &signature, msg, seckey, NULL, jndata != NULL ? ndata : NULL);
    wipe(seckey, sizeof(seckey));
    wipe(ndata, sizeof(ndata));
    CHECKRESULT(!result, "secp256k1_ecdsa_sign failed");

    result = secp256k1_ecdsa_signature_serialize_compact(ctx, sig, &signature);
    CHECKRESULT(!result, "secp256k1_ecdsa_signature_serialize_compact failed");

    return copy_bytes_to_java(penv, sig, 64);
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ecdsa_verify
 * Signature: (J[B[B[B)I
 */
JNIEXPORT jint JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ecdsa_1verify(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jsig, jbyteArray jmsg, jbyteArray jpubkey)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char msg[32];
    secp256k1_ecdsa_signature signature;
    secp256k1_pubkey pubkey;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_signature(penv, ctx, jsig, &signature, "signature")) return 0;
    if (!get_pubkey(penv, ctx, jpubkey, &pubkey)) return 0;
    if (!get_bytes32(penv, jmsg, msg, "message")) return 0;

    result = secp256k1_ecdsa_verify(ctx, &signature, msg, &pubkey);
    return result;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ecdsa_signature_normalize
 * Signature: (J[B[B)I
 */
JNIEXPORT jint JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ecdsa_1signature_1normalize(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jsigin, jbyteArray jsigout)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char sig[64];
    secp256k1_ecdsa_signature signature_in, signature_out;
    int result = 0;
    int return_value = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (jsigout == NULL) {
        JNI_ThrowNull(penv, "output signature");
        return 0;
    }
    if ((*penv)->GetArrayLength(penv, jsigout) != 64) {
        JNI_ThrowSize(penv, "output signature", 64);
        return 0;
    }
    if (!get_signature(penv, ctx, jsigin, &signature_in, "input signature")) return 0;

    return_value = secp256k1_ecdsa_signature_normalize(ctx, &signature_out, &signature_in);
    result = secp256k1_ecdsa_signature_serialize_compact(ctx, sig, &signature_out);
    CHECKRESULT(!result, "secp256k1_ecdsa_signature_serialize_compact failed");

    (*penv)->SetByteArrayRegion(penv, jsigout, 0, 64, (const jbyte*)sig);

    return return_value;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ec_seckey_tweak_add
 * Signature: (J[B[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ec_1seckey_1tweak_1add(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jseckey, jbyteArray jtweak)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char seckey[32], tweak[32];
    jbyteArray jresult = NULL;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_bytes32(penv, jtweak, tweak, "tweak")) {
        wipe(tweak, sizeof(tweak));
        return NULL;
    }
    if (!get_bytes32(penv, jseckey, seckey, "secret key")) {
        wipe(seckey, sizeof(seckey));
        wipe(tweak, sizeof(tweak));
        return NULL;
    }

    result = secp256k1_ec_seckey_tweak_add(ctx, seckey, tweak);
    if (result) jresult = copy_bytes_to_java(penv, seckey, 32);
    wipe(seckey, sizeof(seckey));
    wipe(tweak, sizeof(tweak));
    CHECKRESULT(!result, "secp256k1_ec_seckey_tweak_add failed");

    return jresult;
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_ec_pubkey_combine
 * Signature: (J[[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1ec_1pubkey_1combine(JNIEnv* penv, jclass clazz, jlong jctx, jobjectArray jpubkeys)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char pub[65];
    secp256k1_pubkey* pubkeys;
    secp256k1_pubkey** pubkey_ptrs;
    secp256k1_pubkey combined;
    jbyteArray jpubkey;
    size_t size, count;
    size_t i;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    CHECKRESULT(jpubkeys == NULL, "public keys cannot be null");

    count = (*penv)->GetArrayLength(penv, jpubkeys);
    CHECKRESULT(count < 1, "pubkey array cannot be empty")
    pubkeys = calloc(count, sizeof(secp256k1_pubkey));
    CHECKRESULT(pubkeys == NULL, "memory allocation failed");
    pubkey_ptrs = calloc(count, sizeof(secp256k1_pubkey*));
    CHECKRESULT1(pubkey_ptrs == NULL, "memory allocation failed", free(pubkeys));

    for (i = 0; i < count; i++) {
        pubkey_ptrs[i] = &(pubkeys[i]);
        jpubkey = (jbyteArray)(*penv)->GetObjectArrayElement(penv, jpubkeys, i);
        if (!get_pubkey(penv, ctx, jpubkey, pubkey_ptrs[i])) {
            free(pubkey_ptrs);
            free(pubkeys);
            return NULL;
        }
        (*penv)->DeleteLocalRef(penv, jpubkey);
    }
    result = secp256k1_ec_pubkey_combine(ctx, &combined, (const secp256k1_pubkey* const*)pubkey_ptrs, count);
    free(pubkey_ptrs);
    free(pubkeys);
    CHECKRESULT(!result, "secp256k1_ec_pubkey_combine failed");

    size = 65;
    result = secp256k1_ec_pubkey_serialize(ctx, pub, &size, &combined, SECP256K1_EC_UNCOMPRESSED);
    CHECKRESULT(!result, "secp256k1_ec_pubkey_serialize failed");

    return copy_bytes_to_java(penv, pub, 65);
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_compact_to_der
 * Signature: (J[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1compact_1to_1der(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jsig)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    secp256k1_ecdsa_signature signature;
    unsigned char der[73];
    size_t size;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (!get_signature(penv, ctx, jsig, &signature, "signature")) return NULL;

    size = 73;
    result = secp256k1_ecdsa_signature_serialize_der(ctx, der, &size, &signature);
    CHECKRESULT(!result, "secp256k1_ecdsa_signature_serialize_der failed");
    return copy_bytes_to_java(penv, der, size);
}

/*
 * Class:     io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions
 * Method:    secp256k1_der_to_compact
 * Signature: (J[B)[B
 */
JNIEXPORT jbyteArray JNICALL Java_io_github_yojen7_permafrost_secp256k1_Secp256k1CFunctions_secp256k1_1der_1to_1compact(JNIEnv* penv, jclass clazz, jlong jctx, jbyteArray jsig)
{
    const secp256k1_context* ctx = (const secp256k1_context*)jctx;
    unsigned char sig[73];
    secp256k1_ecdsa_signature signature;
    unsigned char compact[64];
    jsize size;
    int result = 0;

    CHECKRESULT(ctx == NULL, "secp256k1 context cannot be null");
    if (jsig == NULL) {
        JNI_ThrowNull(penv, "signature");
        return NULL;
    }
    size = (*penv)->GetArrayLength(penv, jsig);
    CHECKRESULT(size < 8 || size > 73, "DER signature must be between 8 and 73 bytes");

    (*penv)->GetByteArrayRegion(penv, jsig, 0, size, (jbyte*)sig);
    result = secp256k1_ecdsa_signature_parse_der(ctx, &signature, sig, (size_t)size);
    CHECKRESULT(!result, "secp256k1_ecdsa_signature_parse_der failed");

    result = secp256k1_ecdsa_signature_serialize_compact(ctx, compact, &signature);
    CHECKRESULT(!result, "secp256k1_ecdsa_signature_serialize_compact failed");

    return copy_bytes_to_java(penv, compact, 64);
}
