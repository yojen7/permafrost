/*
 * Copyright 2014-2016 the libsecp256k1 contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Changed for Permafrost by yojen7, 2026, from secp256k1-kmp 0.26.0 (commit 9f6c8564): the context
// is randomized when it is created.

// Modified for Permafrost: moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

import java.security.SecureRandom

/**
 * This class holds the secp256k1 context reference used in JNI code
 */
public object Secp256k1Context {
    //static initializer
    @JvmStatic
    private val context: Long = createRandomized()

    /**
     * The one context, created and then randomized as libsecp256k1's header recommends
     * (secp256k1_context_randomize): every secret-key multiplication (public key from secret key,
     * signing) then runs on values blinded by a secret this process alone holds, which protects
     * the key against side-channel analysis. The results are the same bytes as without it.
     *
     * The seed is 32 bytes from the platform's secure random generator ([SecureRandom]). It goes
     * to C as a JNI byte array; the glue copies it to its stack, gives it to libsecp256k1 and
     * wipes its copy, and the array is zeroed here. This runs once, in this object's initializer,
     * before any other thread can have the context. A context that can't be randomized is not
     * used: 0 comes back, and [getContext] throws. Filling the seed or randomizing can also
     * throw. That path destroys the context and wipes the seed before the exception leaves.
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
