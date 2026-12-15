package io.github.yojen7.permafrost.data.model

import io.github.yojen7.permafrost.domain.bitcoin.carried.ScriptType

/**
 * Bitcoin address with metadata.
 * 
 * ScriptType and DerivationPaths have been extracted to separate files
 * in the same package for better organization.
 * 
 * @see ScriptType
 * @see DerivationPaths
 */
data class BitcoinAddress(
    val address: String,
    val derivationPath: String,
    val index: Int,
    val isChange: Boolean,
    val publicKey: String,
    val scriptType: ScriptType
)
