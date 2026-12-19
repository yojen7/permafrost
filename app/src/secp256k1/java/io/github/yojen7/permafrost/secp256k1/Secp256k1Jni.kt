// Copyright 2013 Google Inc.
// Copyright 2014-2016 the libsecp256k1 contributors
// SPDX-License-Identifier: Apache-2.0

// Modified for Permafrost: pruned to runtime calls and moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

public object Secp256k1Jni : Secp256k1 {
    override fun verify(signature: ByteArray, message: ByteArray, pubkey: ByteArray): Boolean {
        require(signature.size == 64) { "signature must be 64 bytes" }
        require(message.size == 32) { "message must be 32 bytes" }
        require(pubkey.size == 33 || pubkey.size == 65) { "public key must be 33 or 65 bytes" }
        return Secp256k1CFunctions.secp256k1_ecdsa_verify(Secp256k1Context.getContext(), signature, message, pubkey) == 1
    }

    override fun sign(message: ByteArray, privkey: ByteArray, ndata: ByteArray?): ByteArray {
        require(privkey.size == 32) { "private key must be 32 bytes" }
        require(message.size == 32) { "message must be 32 bytes" }
        ndata?.let { require(it.size == 32) { "ndata must be 32 bytes" } }
        val context = Secp256k1Context.getContext()
        return lowRSignature(ndata) { data ->
            Secp256k1CFunctions.secp256k1_ecdsa_sign(context, message, privkey, data)
        }
    }

    override fun signatureNormalize(sig: ByteArray): Pair<ByteArray, Boolean> {
        require(sig.size == 64) { "signature must be 64 bytes" }
        val sigout = ByteArray(64)
        val result = Secp256k1CFunctions.secp256k1_ecdsa_signature_normalize(Secp256k1Context.getContext(), sig, sigout)
        return Pair(sigout, result == 1)
    }

    override fun secKeyVerify(privkey: ByteArray): Boolean {
        if (privkey.size != 32) return false
        return Secp256k1CFunctions.secp256k1_ec_seckey_verify(Secp256k1Context.getContext(), privkey) == 1
    }

    override fun pubkeyCreate(privkey: ByteArray): ByteArray {
        require(privkey.size == 32) { "private key must be 32 bytes" }
        return Secp256k1CFunctions.secp256k1_ec_pubkey_create(Secp256k1Context.getContext(), privkey)
    }

    override fun pubkeyParse(pubkey: ByteArray): ByteArray {
        require(pubkey.size == 33 || pubkey.size == 65) { "public key must be 33 or 65 bytes" }
        return Secp256k1CFunctions.secp256k1_ec_pubkey_parse(Secp256k1Context.getContext(), pubkey)
    }

    override fun privKeyTweakAdd(privkey: ByteArray, tweak: ByteArray): ByteArray {
        require(privkey.size == 32) { "private key must be 32 bytes" }
        require(tweak.size == 32) { "tweak must be 32 bytes" }
        return Secp256k1CFunctions.secp256k1_ec_seckey_tweak_add(Secp256k1Context.getContext(), privkey, tweak)
    }

    override fun pubKeyCombine(pubkeys: Array<ByteArray>): ByteArray {
        require(pubkeys.isNotEmpty()) { "pubkeys must not be empty" }
        pubkeys.forEach { require(it.size == 33 || it.size == 65) { "public key must be 33 or 65 bytes" } }
        return Secp256k1CFunctions.secp256k1_ec_pubkey_combine(Secp256k1Context.getContext(), pubkeys)
    }

    override fun compact2der(sig: ByteArray): ByteArray {
        require(sig.size == 64) { "signature must be 64 bytes" }
        return Secp256k1CFunctions.secp256k1_compact_to_der(Secp256k1Context.getContext(), sig)
    }

    override fun der2compact(sig: ByteArray): ByteArray {
        require(sig.size in 8..73) { "invalid DER signature size" }
        return Secp256k1CFunctions.secp256k1_der_to_compact(Secp256k1Context.getContext(), sig)
    }
}
