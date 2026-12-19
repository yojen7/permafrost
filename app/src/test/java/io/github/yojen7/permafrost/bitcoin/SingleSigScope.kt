package io.github.yojen7.permafrost.bitcoin

import io.github.yojen7.permafrost.btc.KeyPath
import io.github.yojen7.permafrost.signer.Signer
import io.github.yojen7.permafrost.signer.internal.SingleSigSigningScope

/** What the wallet at [accountPath] signs, as `Signer` works it out from a key's account path. */
internal fun singleSigScope(accountPath: String): SingleSigSigningScope = Signer.scopeOf(KeyPath(accountPath))
