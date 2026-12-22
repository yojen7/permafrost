// Copyright 2014-2016 the libsecp256k1 contributors
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

import java.security.SecureRandom

/** Holds the secp256k1 context reference used in JNI code. */
internal object Secp256k1Context {
    @JvmStatic
    private val context: Long = createRandomized()

    /**
     * The one context, randomized as libsecp256k1's header recommends (secp256k1_context_randomize): secret-key
     * multiplications (public key from secret key, signing) then run on blinded values, which protects the key
     * against side-channel analysis. Results are unchanged.
     *
     * The seed is 32 bytes from [SecureRandom]; the JNI glue wipes its copy and the array is zeroed here. This runs
     * once, in this object's initializer, before any other thread can have the context. A context that can't be
     * randomized is not used: 0 comes back and [getContext] throws. If filling the seed or randomizing throws, the
     * context is destroyed and the seed wiped before the exception leaves.
     */
    private fun createRandomized(): Long = contextKeptOnlyWhenRandomized(
        create = {
            Secp256k1CFunctions.secp256k1_context_create(
                Secp256k1CFunctions.SECP256K1_CONTEXT_SIGN or Secp256k1CFunctions.SECP256K1_CONTEXT_VERIFY,
            )
        },
        fillSeed = { SecureRandom().nextBytes(it) },
        randomize = { ctx, seed -> Secp256k1CFunctions.secp256k1_context_randomize(ctx, seed) },
        destroy = { Secp256k1CFunctions.secp256k1_context_destroy(it) },
    )

    /**
     * Returns [create]'s context only when [randomize] returns 1. A 0 from [create] is returned
     * as-is. Every other result, including a throw from [fillSeed] or [randomize], destroys the
     * context. The seed array is zeroed on every path that allocated it.
     */
    internal fun contextKeptOnlyWhenRandomized(
        create: () -> Long,
        fillSeed: (ByteArray) -> Unit,
        randomize: (ctx: Long, seed: ByteArray) -> Int,
        destroy: (Long) -> Unit,
    ): Long {
        val ctx = create()
        if (ctx == 0L) return 0L
        val seed = ByteArray(32)
        var keep = false
        try {
            fillSeed(seed)
            keep = randomize(ctx, seed) == 1
            return if (keep) ctx else 0L
        } finally {
            seed.fill(0)
            if (!keep) destroy(ctx)
        }
    }

    @JvmStatic
    public fun getContext(): Long = if (context != 0L) context else throw Secp256k1Exception("cannot create secp256k1 context") // context can be NULL if there is no memory available
}
