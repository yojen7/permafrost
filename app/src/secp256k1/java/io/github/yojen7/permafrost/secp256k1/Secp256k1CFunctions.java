// Changed for Permafrost by yojen7, 2026, from secp256k1-kmp 0.26.0 (commit 9f6c8564): one native
// method more, secp256k1_context_randomize; native declarations limited to the app's runtime paths.

// Modified for Permafrost: moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1;

public class Secp256k1CFunctions {
    /**
     * All flags' lower 8 bits indicate what they're for. Do not use directly.
     */
    public static final int SECP256K1_FLAGS_TYPE_MASK = ((1 << 8) - 1);
    public static final int SECP256K1_FLAGS_TYPE_CONTEXT = (1 << 0);
    public static final int SECP256K1_FLAGS_TYPE_COMPRESSION = (1 << 1);

    /**
     * The higher bits contain the actual data. Do not use directly.
     */
    public static final int SECP256K1_FLAGS_BIT_CONTEXT_VERIFY = (1 << 8);
    public static final int SECP256K1_FLAGS_BIT_CONTEXT_SIGN = (1 << 9);
    public static final int SECP256K1_FLAGS_BIT_COMPRESSION = (1 << 8);

    /**
     * Flags to pass to secp256k1_context_create, secp256k1_context_preallocated_size, and
     * secp256k1_context_preallocated_create.
     */
    public static final int SECP256K1_CONTEXT_VERIFY = (SECP256K1_FLAGS_TYPE_CONTEXT | SECP256K1_FLAGS_BIT_CONTEXT_VERIFY);
    public static final int SECP256K1_CONTEXT_SIGN = (SECP256K1_FLAGS_TYPE_CONTEXT | SECP256K1_FLAGS_BIT_CONTEXT_SIGN);
    public static final int SECP256K1_CONTEXT_NONE = (SECP256K1_FLAGS_TYPE_CONTEXT);

    /**
     * Flag to pass to secp256k1_ec_pubkey_serialize.
     */
    public static final int SECP256K1_EC_COMPRESSED = (SECP256K1_FLAGS_TYPE_COMPRESSION | SECP256K1_FLAGS_BIT_COMPRESSION);
    public static final int SECP256K1_EC_UNCOMPRESSED = (SECP256K1_FLAGS_TYPE_COMPRESSION);

    /**
     * A musig2 public nonce is simply two elliptic curve points.
     */
    public static final int SECP256K1_MUSIG_PUBLIC_NONCE_SIZE = 66;

    /**
     * A musig2 private nonce is basically two scalars, but should be treated as an opaque blob.
     */
    public static final int SECP256K1_MUSIG_SECRET_NONCE_SIZE = 132;

    /**
     * When aggregating public keys, we cache information in an opaque blob (must not be interpreted).
     */
    public static final int SECP256K1_MUSIG_KEYAGG_CACHE_SIZE = 197;

    /**
     * When creating partial signatures and aggregating them, session data is kept in an opaque blob (must not be interpreted).
     */
    public static final int SECP256K1_MUSIG_SESSION_SIZE = 133;

    public static native long secp256k1_context_create(int flags);

    public static native void secp256k1_context_destroy(long ctx);

    /**
     * Permafrost's addition: libsecp256k1's secp256k1_context_randomize, which blinds the context's
     * secret-key multiplications with a 32-byte seed. Call it on a context no other thread uses
     * yet. Returns 1, or 0 if the context could not be randomized.
     */
    public static native int secp256k1_context_randomize(long ctx, byte[] seed32);

    public static native int secp256k1_ec_seckey_verify(long ctx, byte[] seckey);

    public static native byte[] secp256k1_ec_pubkey_parse(long ctx, byte[] pubkey);

    public static native byte[] secp256k1_ec_pubkey_create(long ctx, byte[] seckey);

    public static native byte[] secp256k1_ecdsa_sign(long ctx, byte[] msg, byte[] seckey, byte[] ndata);

    public static native int secp256k1_ecdsa_verify(long ctx, byte[] sig, byte[] msg, byte[] pubkey);

    public static native int secp256k1_ecdsa_signature_normalize(long ctx, byte[] sigin, byte[] sigout);

    public static native byte[] secp256k1_ec_seckey_tweak_add(long ctx, byte[] seckey, byte[] tweak);

    public static native byte[] secp256k1_ec_pubkey_combine(long ctx, byte[][] pubkeys);

    public static native byte[] secp256k1_compact_to_der(long ctx, byte[] sig);

    public static native byte[] secp256k1_der_to_compact(long ctx, byte[] sig);
}
