# Permafrost

Permafrost is an offline Bitcoin signing app for Android, for someone who uses Sparrow and wants the
keys on a spare phone that never goes online. It opens one wallet at a time: a single-signature
native SegWit (BIP-84) wallet, from a 12- or 24-word seed you made yourself. It reads unsigned
transactions (PSBTs) from QR codes, checks them, signs them, and shows the signed PSBT as QR codes.
It has no network permission.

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
- Signs a PSBT only when every input is a coin of the open wallet and every output pays a
  standard address (P2PKH, P2SH, P2WPKH, P2WSH or Taproot). Otherwise it signs nothing, and says why.

## What it doesn't do

- Replace your paper seed, which is the only backup. Ten wrong passwords, a removed screen lock or a
  factory reset lose the wallet on the phone for good.
- Generate your seed, or show it after import.
- Use the network, copy anything to the clipboard, or allow screenshots.
- Taproot or multisig wallets, message signing, silent payments, or BIP-44 and BIP-49 accounts.

## Docs

To use it:
- [User guide](docs/USER-GUIDE.md): the phone, a seed from dice, setup, import, pairing with
  Sparrow, signing, refusals, backup and recovery.
- [Build](docs/BUILD.md): build from source, sign with your own key, verify, install. Release tags,
  from `v1.0.0-rc3` on, are signed by the key `4553 C2FD 43AD 4AD8 F205 BF2C 9FCD E295 C12A 0B6C`.

To judge it:
- [Security model](docs/SECURITY-MODEL.md): keys at rest and in memory, sessions, what you trust,
  known limits, how it is tested.
- [Signing checks](docs/SIGNING-CHECKS.md): everything checked before a signature leaves the phone.

## Screenshots

The pictures come from a test build with test data, since the app blocks screenshots. The test seed
is public: never send coins to it.

| | | |
|---|---|---|
| ![Home screen listing the wallet with its network and fingerprint](docs/images/home.png)<br>Home | ![Wallet screen with the wallet's facts and the Sign a transaction button](docs/images/wallet.png)<br>The wallet | ![Review screen with the amount sent, the network fee, the total and each output address](docs/images/review.png)<br>The review |
| ![Review screen with a red warning on a high network fee](docs/images/high-fee.png)<br>A high fee | ![Refused review saying Permafrost won't sign this, with the reason and numbered outputs](docs/images/refusal.png)<br>A refusal | ![Signed transaction shown as an animated QR code with its part number](docs/images/signed.png)<br>Signed |

<details>
<summary>Setup and unlock</summary>

| | | |
|---|---|---|
| ![First screen warning that the stored wallet can be lost, before asking to confirm the paper seed](docs/images/before-you-start.png)<br>Before you start | ![Setup screen with the app password and the decoy and duress switches](docs/images/passwords.png)<br>Passwords | ![Unlock screen with one password field](docs/images/unlock.png)<br>Unlock |
| ![Unlock screen with the wrong password message under the field](docs/images/wrong-password.png)<br>Wrong password | ![Home screen with no wallet yet and an Import wallet button](docs/images/home-empty.png)<br>No wallet yet | ![Screen saying the stored wallet can't be opened any more, with a Start over button](docs/images/key-lost.png)<br>Key lost |

</details>

<details>
<summary>Import</summary>

| | | | |
|---|---|---|---|
| ![Import screen choosing 12 or 24 words, with testnet and account number options](docs/images/import-options.png)<br>Import options | ![Seed word entry on the app's own keyboard, with suggestions](docs/images/seed-words.png)<br>Seed words | ![Seed words refused because they don't form a valid seed](docs/images/wrong-word.png)<br>A wrong word | ![Passphrase fields with a mismatch message and the fingerprint](docs/images/passphrase.png)<br>Passphrase |

</details>

<details>
<summary>Wallet and signing</summary>

| | | | |
|---|---|---|---|
| ![Dialog asking for the passphrase, with the fingerprint it gives](docs/images/open-passphrase.png)<br>Passphrase at opening | ![Watch-only descriptor as a QR code and as text, for Sparrow](docs/images/export.png)<br>Export to Sparrow | ![List of receive addresses with their index numbers](docs/images/addresses.png)<br>Addresses | ![One receive address as a QR code, with its text and derivation path](docs/images/address.png)<br>One address |
| ![Camera view scanning an animated QR code, with progress below](docs/images/scan.png)<br>Scanning | ![Scan screen saying the animated QR code stopped](docs/images/scan-stopped.png)<br>Scan stopped | ![List of accounts with the one in use marked](docs/images/accounts.png)<br>Accounts | ![Dialog confirming the removal of an account](docs/images/remove-account.png)<br>Remove an account |

</details>

<details>
<summary>Settings and tools</summary>

| | | | |
|---|---|---|---|
| ![Settings screen with security, tools, danger zone and about sections](docs/images/settings.png)<br>Settings | ![Change password dialog with a warning to keep passwords different](docs/images/change-password.png)<br>Change password | ![Dialog choosing how long the screen stays on](docs/images/keep-screen-on.png)<br>Keep screen on | ![Dialog asking for the password before deleting the wallet](docs/images/delete-wallet.png)<br>Delete wallet |
| ![List of possible last words for a seed](docs/images/last-word.png)<br>Last word | ![Word entry for checking the paper backup against the wallet](docs/images/check-backup.png)<br>Check the backup | ![About screen with the version, source commit and certificate hashes](docs/images/about.png)<br>About |  |

</details>

## Origin

Permafrost is a modified version of [MetroVault](https://github.com/gorunjinian/MetroVault) by
Gorun Jinian, changed since 2026-12-11; [NOTICE](NOTICE) names the commit it started from. It has
its own app ID, so it installs beside MetroVault and shares no data with it.

## License

Permafrost is free software under the GNU General Public License, version 3 or (at your option) any
later version (`GPL-3.0-or-later`), in [LICENSE.txt](LICENSE.txt). It comes with no warranty, to the
extent permitted by applicable law. Code and data it took from other projects keep their own
licences: [NOTICE](NOTICE) lists each.
