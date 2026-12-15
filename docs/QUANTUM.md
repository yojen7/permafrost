# Quantum considerations

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/`.

Permafrost makes no claim of protection against quantum computers. That depends on Bitcoin adopting
a post-quantum output type and signature scheme. As of December 2026, none has been adopted.

<!-- PENDING: re-check the status of post-quantum proposals at release. -->

What the app can do today is avoid putting your public keys on the chain before you spend. This page
says what is exposed, and when.

## What each output type puts on the chain

- **P2WPKH** (native SegWit, `bc1q…`), the only type Permafrost's wallet uses. The output holds a
  hash of the public key. The key itself appears on the chain only when the output is spent, in the
  spending transaction's witness.
- **P2TR** (Taproot, `bc1p…`). The output holds the public key itself, from the moment the output
  is created.

## What Permafrost does about Taproot

- It has no Taproot wallets, no Taproot addresses and no `tr(` descriptors.
- It refuses any input that isn't P2WPKH, and any input that carries a Taproot field: BIP-371 key
  types `0x13` to `0x18`, read in any encoding (`domain/service/psbt/SigningGate.kt`).
- It signs with ECDSA only, and makes no Schnorr signatures.
- It **does** let you pay to a Taproot address, when the output is exactly a 32-byte segwit
  version 1 program. That output's key is the recipient's, not yours. Your change still goes to
  your P2WPKH addresses, because the wallet has no other kind.

## What still exposes your keys

1. **Spending.** When you spend from an address, its public key is published. Coins left at that
   address afterwards sit behind a published key.
2. **Address reuse.** Receiving again at an address you have already spent from puts new coins
   behind a published key. Sparrow hands out the next unused address by default: use a new address
   for every receive.
3. **The account xpub.**
   - The xpub you give Sparrow derives every public key of the account.
   - It isn't published on the chain, but whoever holds it holds all your public keys.
   - Keep it between your own Sparrow and your own server ([COMPANION-SETUP.md](COMPANION-SETUP.md)).
   - Sparrow also writes the xpub into each PSBT it makes, so a PSBT reveals as much as the xpub.

## Further reading

The audit record holds a maintainers' note, `PQ-UPGRADE.md`. It describes what would have to change
to add a post-quantum output type:
- where secp256k1 and today's script types are fixed in the code;
- QR capacity for signatures of several kilobytes;
- what helps now.

It was written for MetroVault's code, so its file paths are MetroVault's.

<!-- PENDING: link PQ-UPGRADE.md once the audit record's public location is decided, or move a revised copy into docs/. -->
