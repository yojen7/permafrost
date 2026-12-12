# Permafrost

Permafrost is a bare Bitcoin cold signer for Android. It holds a seed, reads
transactions to sign from QR codes, and gives the signatures back as QR codes.
It asks for no network permission.

## Origin

Permafrost is a modified version of
[MetroVault](https://github.com/gorunjinian/MetroVault), by Gorun Jinian.
yojen7 changed it, starting on 2026-12-11, from MetroVault commit `44d806a`.
Every change is a commit in this repository after that one. `NOTICE` says the
same.

- The app ID is `io.github.yojen7.permafrost`, so Permafrost installs beside
  MetroVault and shares no data with it.
- It needs Android 15 (API 35) or later.
- The Kotlin packages keep MetroVault's names (`com.gorunjinian.metrovault`),
  so its files map one to one onto MetroVault's.

## Removed from MetroVault

- Silent payments (BIP-352): no silent-payment wallets, addresses, sending or
  spending. A PSBT that carries any BIP-375 or BIP-376 field is refused at the
  review and again at signing.
- Taproot wallets and Taproot signing: no Taproot (BIP-86) wallets, address
  type, `tr(` descriptors or exports, and no Taproot input or message is
  signed (no Schnorr signatures). Transactions that pay to `bc1p` and other
  segwit v1+ outputs are still read, shown and signed.
- Seed generation: no Create Wallet flow, no coin or dice entropy screens and
  no BIP-85 child seeds. Seeds are made elsewhere and imported; BIP-39
  checksum validation and Calculate Last Word stay. The one mnemonic the app
  still makes is the throwaway wallet of a duress unlock.
- Private-key and seed reveal: no address key (WIF) dialog, no BIP32 root
  key screen, no account or BIP48 xprv, no spending descriptor, and no seed
  phrase screen or SeedQR.
- Stateless wallets: no Import Stateless and no memory-only wallet. Every
  wallet is stored in the vault.
- Sign Anyway: a transaction with more than one segwit v0 input whose PSBT
  leaves out the previous transactions is refused, with no override. The
  refusal says how to get them from Sparrow (import the keystore through its
  Krux pane).
- Multisig: no multisig wallets, cosigners, setup imports or exports, and no
  saved-keys manager. A stored multisig record is refused, and so is a PSBT
  with an input that needs several signatures.
- Account types other than BIP-84: no BIP-44 or BIP-49 wallets, no address
  type switch and no start-index setting. A stored record with another path is
  refused, and so is a PSBT with an input that isn't single-key native segwit
  (P2WPKH), which the app can't size or check.
- Several seeds in a vault: a vault holds one wallet.
- Saved passphrases: a BIP-39 passphrase is never stored. A wallet with one
  asks for it each time it opens, and a passphrase that gives another master
  fingerprint than the one recorded at import is refused, naming both.
- Partial signing: a PSBT is signed only when every input is a coin of the
  open wallet (its key derivation names exactly one key of this seed, on the
  wallet's receive or change branch, and the coin pays that key), and then
  every input is signed. Otherwise nothing is signed, and the review says why
  with Sign disabled, before anything is signed. A testnet PSBT shown to a
  mainnet wallet, or the reverse, is refused as one for the other network. No
  payjoin or coinjoin, and no input already finalized elsewhere.
- Signing extras: no Finalize, no raw-transaction view and no message
  signing.
- Scanning anything but a PSBT: the scanner reads PSBTs only (base64 or hex
  text, `ur:crypto-psbt`, `ur:psbt`, `ur:bytes`). No SeedQR, CompactSeedQR or
  `ur:crypto-bip39` import, no BBQr, no `p1/n` parts, no Key Check. A signed
  PSBT is shown as `ur:crypto-psbt` only.
- Address tools: no Check Address. Addresses are a plain list and a detail
  view, and the one export is the account's `wpkh` descriptor as a QR code for
  Sparrow's Krux pane.
- Biometric unlock, with its biometric duress wipe, and auto-open of the only
  wallet. Unlocking takes the password.
- Clipboard copy: nothing is ever copied.
- Extras: no appearance settings (the app follows the system's light or dark
  mode), no wallet-card shortcuts, no drag-reorder, no White Paper, library
  list or quotes, and no debug logging.

## Seed text

Seeds are typed or scanned in, so Permafrost accepts only text that every
wallet reads the same way:

- Mnemonic words come from the English BIP-39 wordlist only.
- A BIP-39 passphrase is printable ASCII only (space to `~`). It can't start
  or end with a space; spaces inside it are fine.

## Building

Build it yourself and sign it with your own key.

```bash
# Debug build
./gradlew assembleDebug

# Release build: the signing key comes from keystore.properties, or from the
# KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD environment
# variables (app/build.gradle.kts)
./gradlew assembleRelease
```

## Documentation

The files in `docs/` come from MetroVault and are not yet revised for
Permafrost. Where they describe a feature listed above as removed, Permafrost
does not have it.

## License

Permafrost is free software under the GNU General Public License, version 3
or (at your option) any later version (`GPL-3.0-or-later`). The full text is
in [LICENSE.txt](./LICENSE.txt). It comes with no warranty, to the extent
permitted by applicable law (sections 15 and 16 of the license).

MetroVault's license and acknowledgments, as MetroVault's README gives them:

> MetroVault is free software, licensed under the **GNU General Public License v3.0 or later** (`GPL-3.0-or-later`). You are free to use, study, share, and modify it; any distributed derivative must remain free software under the same license. See [LICENSE.txt](./LICENSE.txt) for the full text.
>
> The companion libraries are separate works under their own licenses: the Bitcoin library [vaultovich](https://github.com/gorunjinian/vaultovich) is Apache License 2.0 (as is the upstream bitcoin-kmp it forks), and the QR library [bcur-kotlin](https://github.com/gorunjinian/bcur-kotlin) is MIT License.
>
> - [Bitcoin](https://bitcoin.org) - The protocol that makes this all possible
> - [ACINQ](https://github.com/ACINQ) - For bitcoin-kmp and the secp256k1-kmp bindings that vaultovich builds on
> - [Jetpack Compose](https://developer.android.com/jetpack/compose) - Modern Android UI toolkit
> - [ZXing](https://github.com/zxing/zxing) - QR code generation and scanning
> - The open-source Bitcoin community for BIP standards
