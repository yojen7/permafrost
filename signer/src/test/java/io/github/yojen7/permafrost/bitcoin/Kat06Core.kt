package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.utils.Either
import io.github.yojen7.permafrost.signer.PsbtOutputOwnership
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.SigningRefusal
import io.github.yojen7.permafrost.signer.internal.PsbtOutputClassifier
import io.github.yojen7.permafrost.signer.internal.PsbtSigner
import io.github.yojen7.permafrost.signer.internal.SigningGate
import io.github.yojen7.permafrost.signer.internal.SingleSigAccount
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/** kat-06's testnet wallet ([Kat06]) as the signing core's own parts take it. */
internal val Kat06.account: SingleSigAccount get() = SingleSigAccount(fingerprint, accountPath, accountKey)

internal val Kat06.scope: SingleSigSigningScope get() = Signer.scopeOf(accountPath)

/** The signing gate, as the review asks it for that wallet. */
internal fun Kat06.gate(psbt: Psbt): SigningRefusal? = SigningGate.check(psbt, walletKey(master, true), scope).left

/** What the signer does with [psbt] for that wallet. */
internal fun Kat06.sign(psbt: Psbt): Either<SigningRefusal, Psbt> =
    PsbtSigner.signParsedPsbt(psbt, walletKey(master, true), scope = scope)

/** Whose each output of [psbt] is, as `Signer.review` judges it for that wallet. */
internal fun Kat06.ownership(psbt: Psbt): List<PsbtOutputOwnership> =
    PsbtOutputClassifier.classify(psbt, walletKey(master, true), scope)!!
