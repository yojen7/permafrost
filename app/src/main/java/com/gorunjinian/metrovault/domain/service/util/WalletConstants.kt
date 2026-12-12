package com.gorunjinian.metrovault.domain.service.util

/**
 * Centralized constants for wallet and address operations.
 *
 * Avoids magic numbers scattered across services and ensures consistency.
 */
object WalletConstants {

    /**
     * Number of addresses on each branch to scan when deciding whether an output pays the wallet
     * (`AddressService.checkAddressBelongsToWallet`). Higher value = slower but covers wallets with
     * more transaction history.
     */
    const val SINGLE_SIG_ADDRESS_GAP = 2000
}
