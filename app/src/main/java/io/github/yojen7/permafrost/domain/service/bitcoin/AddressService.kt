package io.github.yojen7.permafrost.domain.service.bitcoin

import io.github.yojen7.permafrost.btc.*
import io.github.yojen7.permafrost.data.model.BitcoinAddress
import io.github.yojen7.permafrost.signer.chainHash

class AddressService {

    fun generateAddress(
        accountPublicKey: DeterministicWallet.ExtendedPublicKey,
        index: Int,
        isChange: Boolean,
        isTestnet: Boolean = false
    ): BitcoinAddress? {
        return try {
            val chain = chainHash(isTestnet)
            val changeIndex = if (isChange) 1L else 0L
            val addressKey = accountPublicKey
                .derivePublicKey(changeIndex)
                .derivePublicKey(index.toLong())

            val publicKey = addressKey.publicKey
            val address = Bitcoin.computeP2WpkhAddress(publicKey, chain)

            val fullPath = "${accountPublicKey.path}/$changeIndex/$index"

            BitcoinAddress(
                address = address,
                derivationPath = fullPath,
                index = index,
                isChange = isChange,
                publicKey = publicKey.toHex()
            )
        } catch (_: Exception) {
            null
        }
    }
}
