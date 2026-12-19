package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType

data class BitcoinAddress(
    val address: String,
    val derivationPath: String,
    val index: Int,
    val isChange: Boolean,
    val publicKey: String,
    val scriptType: ScriptType
)
