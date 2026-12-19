package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.feature.transaction.components.OutputWithType
import io.github.yojen7.permafrost.signer.Review
import io.github.yojen7.permafrost.signer.Signer

/** kat-06's review ([Kat06]) as the view model gets it: through `Signer.review`, for the testnet wallet. */
internal fun Kat06.readable(psbt: Psbt): Review.Readable =
    Signer.review(Psbt.write(psbt).toByteArray(), walletKey(master, isTestnet = true)) as Review.Readable

/** The review's rows for [psbt], as the view model builds them. */
internal fun Kat06.review(psbt: Psbt): List<OutputWithType> =
    readable(psbt).let { review -> review.details.outputs.zip(review.outputs) { output, owner -> OutputWithType.of(output, owner) } }
