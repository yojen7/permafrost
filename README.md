# Permafrost

Permafrost is an offline Bitcoin signing app for Android. It opens one password-protected space at
a time, with at most one seed in that space. It reads unsigned transactions (PSBTs) from QR codes,
checks them, signs them, and shows the signed PSBT as QR codes. It has no network permission.

**Pre-release: don't use it with real funds.** Report security problems privately, as
[SECURITY.md](SECURITY.md) says.

Sparrow, on another computer, keeps a watch-only copy of the wallet, builds the transactions and
broadcasts them.

## Why

A common way to sign offline is a spare laptop running Bitcoin Core with its network cable
unplugged. Permafrost does the same on a small phone. Its signatures come from Bitcoin Core's
libsecp256k1, and all of its Bitcoin and signing code is in this repository and built from source;
the PSBT and transaction code is a pruned copy of ACINQ's bitcoin-kmp. You roll your seed with
dice, so the phone never generates it, and the stored wallet is locked to the phone's StrongBox
secure element and screen lock.

## What the phone needs

- Android 15 (API level 35) or later, on 64-bit ARM.
- A StrongBox secure element.
- A screen lock: a PIN, pattern or password.
- A back camera, to scan QR codes.

Without StrongBox or a screen lock, a release build refuses to run. It has no fallback.

## What it does

- Imports a seed of 12 or 24 English BIP-39 words, with an optional passphrase that is never saved.
- Lists the valid last words of a seed you rolled with dice.
- Shows the wallet's addresses, and exports its watch-only descriptor to Sparrow.
- Signs a PSBT only when every input is a coin of the open wallet and every output pays one of the
  five standard address types. Otherwise it signs nothing, and says why.

## What it doesn't do

- Generate your seed, or show it after import.
- Use the network, copy anything to the clipboard, or allow screenshots.
- Taproot or multisig wallets, message signing, silent payments, or BIP-44 and BIP-49 accounts.

## Docs

To use it:
- [User guide](docs/USER-GUIDE.md): the phone, a seed from dice, setup, import, pairing with
  Sparrow, signing, refusals, backup and recovery.
- [Build](docs/BUILD.md): build from source, sign with your own key, verify, install.

To judge it:
- [Security model](docs/SECURITY-MODEL.md): keys at rest and in memory, sessions, what you trust,
  known limits, how it is tested.
- [Signing checks](docs/SIGNING-CHECKS.md): everything checked before a signature leaves the phone.

## Screenshots

| | | |
|---|---|---|
| ![The review](docs/images/review.png)<br>The review | ![A refusal](docs/images/refusal.png)<br>A refusal | ![The signed PSBT](docs/images/signed-psbt.png)<br>The signed PSBT, frame 1 of 2 |

Taken on an emulator from a debug build at the tag, with the BIP-39 test mnemonic on testnet.
Never send coins to it.

## Origin

Permafrost is a modified version of [MetroVault](https://github.com/gorunjinian/MetroVault) by
Gorun Jinian, changed since 2026-12-11; [NOTICE](NOTICE) names the commit it started from. It has
its own app ID, so it installs beside MetroVault and shares no data with it.

## License

Permafrost is free software under the GNU General Public License, version 3 or (at your option) any
later version (`GPL-3.0-or-later`), in [LICENSE.txt](LICENSE.txt). It comes with no warranty, to the
extent permitted by applicable law. Code and data it took from other projects keep their own
licences: [NOTICE](NOTICE) lists each.
