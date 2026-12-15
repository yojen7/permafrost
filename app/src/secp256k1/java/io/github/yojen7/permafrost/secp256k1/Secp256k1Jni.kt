/*
 * Copyright 2013 Google Inc.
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

// Modified for Permafrost: pruned to runtime calls and moved to io.github.yojen7.permafrost.secp256k1; see ABSORBED.md

package io.github.yojen7.permafrost.secp256k1

public object Secp256k1Jni : Secp256k1 {
    private fun unavailable(operation: String): Nothing =
        throw Secp256k1Exception("Secp256k1.$operation is not available in Permafrost")

    private fun moduleNotBuilt(module: String): Nothing =
        throw Secp256k1Exception("libsecp256k1's $module module is not built into Permafrost")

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
        var signature = Secp256k1CFunctions.secp256k1_ecdsa_sign(context, message, privkey, ndata)
        if (ndata != null || signature[0] >= 0) return signature
        val counterData = ByteArray(32)
        try {
            var counter = 1
            while (signature[0] < 0) {
                for (i in 0..3) counterData[i] = (counter ushr (8 * i)).toByte()
                signature = Secp256k1CFunctions.secp256k1_ecdsa_sign(context, message, privkey, counterData)
                counter++
            }
            return signature
        } finally {
            counterData.fill(0)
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

    override fun privKeyNegate(privkey: ByteArray): ByteArray = unavailable("privKeyNegate")

    override fun privKeyTweakAdd(privkey: ByteArray, tweak: ByteArray): ByteArray {
        require(privkey.size == 32) { "private key must be 32 bytes" }
        require(tweak.size == 32) { "tweak must be 32 bytes" }
        return Secp256k1CFunctions.secp256k1_ec_seckey_tweak_add(Secp256k1Context.getContext(), privkey, tweak)
    }

    override fun privKeyTweakMul(privkey: ByteArray, tweak: ByteArray): ByteArray = unavailable("privKeyTweakMul")

    override fun pubKeyNegate(pubkey: ByteArray): ByteArray = unavailable("pubKeyNegate")

    override fun pubKeyTweakAdd(pubkey: ByteArray, tweak: ByteArray): ByteArray = unavailable("pubKeyTweakAdd")

    override fun pubKeyTweakMul(pubkey: ByteArray, tweak: ByteArray): ByteArray = unavailable("pubKeyTweakMul")

    override fun pubKeyCombine(pubkeys: Array<ByteArray>): ByteArray {
        require(pubkeys.isNotEmpty()) { "pubkeys must not be empty" }
        pubkeys.forEach { require(it.size == 33 || it.size == 65) { "public key must be 33 or 65 bytes" } }
        return Secp256k1CFunctions.secp256k1_ec_pubkey_combine(Secp256k1Context.getContext(), pubkeys)
    }

    override fun ecdh(privkey: ByteArray, pubkey: ByteArray): ByteArray = moduleNotBuilt("ECDH")

    override fun ecdhRaw(privkey: ByteArray, pubkey: ByteArray): ByteArray = moduleNotBuilt("ECDH")

    override fun ecdsaRecover(sig: ByteArray, message: ByteArray, recid: Int): ByteArray = moduleNotBuilt("recovery")

    override fun compact2der(sig: ByteArray): ByteArray {
        require(sig.size == 64) { "signature must be 64 bytes" }
        return Secp256k1CFunctions.secp256k1_compact_to_der(Secp256k1Context.getContext(), sig)
    }

    override fun der2compact(sig: ByteArray): ByteArray {
        require(sig.size in 8..73) { "invalid DER signature size" }
        return Secp256k1CFunctions.secp256k1_der_to_compact(Secp256k1Context.getContext(), sig)
    }

    override fun verifySchnorr(signature: ByteArray, data: ByteArray, pub: ByteArray): Boolean = moduleNotBuilt("Schnorr signature")

    override fun signSchnorr(data: ByteArray, sec: ByteArray, auxrand32: ByteArray?): ByteArray = moduleNotBuilt("Schnorr signature")

    override fun musigNonceGen(sessionRandom32: ByteArray, privkey: ByteArray?, pubkey: ByteArray, msg32: ByteArray?, keyaggCache: ByteArray?, extraInput32: ByteArray?): ByteArray = moduleNotBuilt("MuSig")

    override fun musigNonceGenCounter(nonRepeatingCounter: ULong, privkey: ByteArray, msg32: ByteArray?, keyaggCache: ByteArray?, extraInput32: ByteArray?): ByteArray = moduleNotBuilt("MuSig")

    override fun musigNonceAgg(pubnonces: Array<ByteArray>): ByteArray = moduleNotBuilt("MuSig")

    override fun musigPubkeyAgg(pubkeys: Array<ByteArray>, keyaggCache: ByteArray?): ByteArray = moduleNotBuilt("MuSig")

    override fun musigPubkeyTweakAdd(keyaggCache: ByteArray, tweak32: ByteArray): ByteArray = moduleNotBuilt("MuSig")

    override fun musigPubkeyXonlyTweakAdd(keyaggCache: ByteArray, tweak32: ByteArray): ByteArray = moduleNotBuilt("MuSig")

    override fun musigNonceProcess(aggnonce: ByteArray, msg32: ByteArray, keyaggCache: ByteArray): ByteArray = moduleNotBuilt("MuSig")

    override fun musigPartialSign(secnonce: ByteArray, privkey: ByteArray, keyaggCache: ByteArray, session: ByteArray): ByteArray = moduleNotBuilt("MuSig")

    override fun musigPartialSigVerify(psig: ByteArray, pubnonce: ByteArray, pubkey: ByteArray, keyaggCache: ByteArray, session: ByteArray): Int = moduleNotBuilt("MuSig")

    override fun musigPartialSigAgg(session: ByteArray, psigs: Array<ByteArray>): ByteArray = moduleNotBuilt("MuSig")
}
