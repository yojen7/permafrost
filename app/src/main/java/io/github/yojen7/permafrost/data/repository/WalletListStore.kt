package io.github.yojen7.permafrost.data.repository

import io.github.yojen7.permafrost.core.run.ReadState
import io.github.yojen7.permafrost.core.run.State
import io.github.yojen7.permafrost.data.model.WalletMetadata

/**
 * The in-memory wallet list, in display order, that the UI observes through [wallets].
 *
 * It mirrors storage but never writes to it; callers keep the two in step, normally by persisting
 * through the open vault session first and applying the change here only once that write succeeded.
 * Each operation is a single atomic [State.update], so concurrent operations never
 * lose one another's changes. A caller's find → persist → [replace] sequence is not atomic as a
 * whole, though: two such sequences racing on the same wallet can still overwrite each other.
 */
class WalletListStore {

    private val _wallets = State<List<WalletMetadata>>(emptyList())
    val wallets: ReadState<List<WalletMetadata>> = _wallets

    /** The current list. An immutable snapshot, safe to iterate while others mutate the store. */
    val current: List<WalletMetadata> get() = _wallets.value

    fun find(walletId: String): WalletMetadata? = _wallets.value.find { it.id == walletId }

    /** Replaces the whole list, e.g. after loading it from storage. */
    fun replaceAll(wallets: List<WalletMetadata>) {
        _wallets.value = wallets.toList()
    }

    fun add(metadata: WalletMetadata) {
        _wallets.update { it + metadata }
    }

    /** Swaps in [updated] for the wallet with the same id. A no-op when that wallet isn't listed. */
    fun replace(updated: WalletMetadata) {
        _wallets.update { list -> list.map { if (it.id == updated.id) updated else it } }
    }

    fun remove(walletId: String) {
        _wallets.update { list -> list.filterNot { it.id == walletId } }
    }

    fun clear() {
        _wallets.value = emptyList()
    }
}
