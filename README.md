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
- It needs Android 15 (API 35) or later, a StrongBox secure element and a
  screen lock (PIN or password). Without StrongBox, setup refuses; there is
  no software fallback.
- The Kotlin packages are `io.github.yojen7.permafrost` (with the absorbed
  Bitcoin and secp256k1 packages under `.btc` and `.secp256k1`).

## Removed from MetroVault

- Silent payments (BIP-352): no silent-payment wallets, addresses, sending or
  spending. A PSBT that carries any BIP-375 or BIP-376 field is refused at the
  review and again at signing.
- Taproot wallets and Taproot signing: no Taproot (BIP-86) wallets, address
  type, `tr(` descriptors or exports, and no Taproot input or message is
  signed (no Schnorr signatures). A PSBT with an input that carries a Taproot
  field is refused. Transactions that pay a Taproot address (`bc1p`, exactly
  32 bytes) are still read, shown and signed.
- Paying anything but an address: every output must be one of five address
  types (P2PKH, P2SH, P2WPKH, P2WSH, or P2TR with exactly a 32-byte program),
  or the transaction is refused at the review and again at signing, with a
  reason naming the outputs. Refused: a segwit version 1 output that is not 32
  bytes long and any output of segwit version 2 to 16 (anyone can spend
  them, though they read as `bc1p…` or `bc1z…` addresses), `OP_RETURN` with
  any amount, bare multisig, bare public keys and every other bare script.
  The review shows such an output as a non-standard script or as unknown,
  never as an address.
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
  Jade pane).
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
  payjoin or coinjoin, and no input already finalized elsewhere. Every
  signature is verified after it is made; if one fails, none is released.
- Signing extras: no Finalize, no raw-transaction view and no message
  signing.
- Scanning anything but a PSBT: the scanner reads PSBTs only (base64 or hex
  text, `ur:crypto-psbt`, `ur:psbt`, `ur:bytes`). No SeedQR, CompactSeedQR or
  `ur:crypto-bip39` import, no BBQr, no `p1/n` parts, no Key Check. A signed
  PSBT is shown as `ur:crypto-psbt` only.
- Address tools: no Check Address. Addresses are a plain list and a detail
  view, and the one export is the account's `wpkh` descriptor for Sparrow's
  Jade pane (Sparrow then labels the keystore "Jade"): a `ur:crypto-output` QR
  code, with the descriptor and its checksum as text under it. Accounts have
  numbers only, no names.
- Biometric unlock, with its biometric duress wipe, and auto-open of the only
  wallet. Unlocking takes the password, then the screen lock.
- MetroVault's storage: EncryptedSharedPreferences (and with it
  `security-crypto`, Tink and gson), the stored password verifiers, the two
  vault files and their padding. See "Seed storage" below.
- The timed lockouts after wrong passwords, and the switch for the wipe
  after wrong passwords: the wipe is always on.
- Setting, changing or removing a decoy or duress password after setup.
  Both are set at first setup or never; a session can change its own
  password.
- Delete Wallet on a wallet's own screen: "Delete wallet" (Settings, Danger zone)
  empties the vault.
- Clipboard copy: nothing is ever copied.
- Extras: no appearance settings (the app follows the system's light or dark
  mode), no wallet-card shortcuts, no drag-reorder, no White Paper, library
  list or quotes, and no debug logging.

## Seed storage

- One key in the StrongBox secure element, usable only after the screen
  lock has been confirmed for that one operation, and only while the device
  is unlocked. It is mixed into the password derivation: PBKDF2 of the app
  password (600,000 iterations), then HMAC-SHA256 under the StrongBox key,
  then HKDF to the key of a vault. Every password guess costs the screen
  lock prompt and an operation of this device's secure element, and a copy
  of the vault file can't be searched offline.
- One file of one size with three slots. A slot is a vault, encrypted with
  AES-256-GCM, or random bytes. No password verifier is stored.
- Unlock: the app password, then the system's screen lock prompt, then all
  three slots are tried.
- First setup sets the app password and, optionally, a decoy password (it
  opens a second, separate vault) and a duress password (typed at unlock, it
  wipes everything, then opens a vault with a new wallet that looks like an
  ordinary import). When one password
  opens two vaults, the duress one wins, then the decoy, then the main one.
- The tenth wrong app password since the last main unlock wipes everything.
  A wipe deletes the StrongBox key first, then the files.
- The vault is lost for good if the screen lock is removed, or reset without
  the old one, on a system downgrade and on a factory reset. Changing the
  PIN or password normally, or a system update, does not lose it. After a
  loss, restore from the paper seed.
- Camera access is asked for only while the app is locked, at setup and on
  the unlock screen: the system's question pauses the app, and a pause locks
  it.

## Seed text

Seeds are typed or scanned in, so Permafrost accepts only text that every
wallet reads the same way:

- Mnemonic words come from the English BIP-39 wordlist only.
- A BIP-39 passphrase is printable ASCII only (space to `~`). It can't start
  or end with a space; spaces inside it are fine.

## Building

Build it yourself and sign it with your own key.

```bash
# Debug build: app ID io.github.yojen7.permafrost.debug, with a "DEBUG BUILD"
# banner; on a device without StrongBox (an emulator) its key is not in
# StrongBox, and the banner says so
./gradlew assembleDebug

# Release build: the signing key comes from keystore.properties, or from the
# KEYSTORE_PATH, KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD environment
# variables (app/build.gradle.kts)
./gradlew assembleRelease
```

## Documentation

The files in `docs/` come from MetroVault and are not yet revised for
Permafrost. Where they describe a feature listed above as removed, Permafrost
does not have it. Their storage, password, lockout, wipe and decoy sections
describe MetroVault's; Permafrost's is "Seed storage" above.

## License

Permafrost is free software under the GNU General Public License, version 3
or (at your option) any later version (`GPL-3.0-or-later`). The full text is
in [LICENSE.txt](./LICENSE.txt). It comes with no warranty, to the extent
permitted by applicable law (sections 15 and 16 of the license).

The libraries in the app are separate works under their own licenses. Besides
the code carried in the app, named below, they are all under the Apache License,
Version 2.0, as their published POMs say: AndroidX with Jetpack Compose and
Material 3, the Kotlin standard library, kotlinx.coroutines and
kotlinx.serialization, Guava's
listenablefuture and JSpecify. The app shows
no list of them: this section and [NOTICE](./NOTICE) are the notices.

Permafrost's Bitcoin library is ACINQ's [bitcoin-kmp](https://github.com/ACINQ/bitcoin-kmp)
0.34.1 (Apache License 2.0, [LICENSE-APACHE-2.0.txt](./LICENSE-APACHE-2.0.txt)), whose source is
carried unmodified in `app/src/bitcoin-kmp` and compiled with the app; no ACINQ binary is
downloaded. The wrapper it calls for elliptic-curve operations, ACINQ's
[secp256k1-kmp](https://github.com/ACINQ/secp256k1-kmp) 0.26.0 (Apache License 2.0), is carried
in `app/src/secp256k1` and built with the app, together with Bitcoin Core's
[libsecp256k1](https://github.com/bitcoin-core/secp256k1) (MIT License,
[LICENSE-MIT-libsecp256k1.txt](./LICENSE-MIT-libsecp256k1.txt)), whose source is there unmodified. The few pieces of
vaultovich it still uses are carried in `domain/bitcoin/carried` under vaultovich's Apache License
2.0 ([LICENSE-APACHE-2.0.txt](./LICENSE-APACHE-2.0.txt), [NOTICE](./NOTICE)).

Permafrost's QR code encoder and decoder are ZXing's (release 3.5.4, by the
ZXing authors), trimmed and changed for Permafrost, in
`app/src/main/java/io/github/yojen7/permafrost/core/qr/zxing/`. They are under
the Apache License, Version 2.0, in
[LICENSE-APACHE-2.0.txt](./LICENSE-APACHE-2.0.txt); see [NOTICE](./NOTICE).

Permafrost's BC-UR (Uniform Resources) encoder and decoder, which carry PSBTs in
animated QR codes, come from bcur-kotlin (release 1.1.0, by gorunjinian),
trimmed, made strict and rewritten for Permafrost, in
`app/src/main/java/io/github/yojen7/permafrost/core/qr/ur/`. They are under the
MIT License, in [LICENSE-MIT-bcur-kotlin.txt](./LICENSE-MIT-bcur-kotlin.txt);
bcur-kotlin ports them from Sparrow's hummingbird (Apache License 2.0). See
[NOTICE](./NOTICE).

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
