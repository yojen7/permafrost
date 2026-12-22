package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.ByteVector
import io.github.yojen7.permafrost.btc.PrivateKey
import io.github.yojen7.permafrost.btc.psbt.Psbt
import io.github.yojen7.permafrost.btc.psbt.SignPsbtResult
import io.github.yojen7.permafrost.btc.psbt.UpdateFailure
import io.github.yojen7.permafrost.btc.utils.Either

/** [signer] (bitcoin-kmp's by default), with every signature it hands back kept in [made]. */
internal fun recording(
    made: MutableList<ByteVector>,
    signer: (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index -> unsigned.sign(key, index) },
): (Psbt, PrivateKey, Int) -> Either<UpdateFailure, SignPsbtResult> = { unsigned, key, index ->
    signer(unsigned, key, index).also { result -> result.right?.let { made += it.sig } }
}
