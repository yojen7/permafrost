package com.gorunjinian.metrovault.domain.service.util

/**
 * Centralized constants for wallet and address operations.
 *
 * Avoids magic numbers scattered across services and ensures consistency.
 */
object WalletConstants {

    /**
     * How many addresses of each branch, receive and change, the app knows: indices 0 to 1999.
     * One bound for everything (`AddressIndexBound`): the gap scan that decides whether an output
     * pays the wallet (`AddressService.checkAddressBelongsToWallet`) looks at these, the Addresses
     * screen shows no more, and a transaction paying the wallet at a deeper index is refused.
     */
    const val SINGLE_SIG_ADDRESS_GAP = 2000
}
