# Permafrost

Permafrost is an offline Bitcoin signing app for Android, for someone who uses Sparrow and wants the
keys on a spare phone that never goes online. It opens one wallet at a time: a single-signature
native SegWit (BIP-84) wallet, from a 12- or 24-word seed you made yourself. It reads unsigned
transactions (PSBTs) from QR codes, checks them, signs them, and shows the signed PSBT as QR codes.
It has no network permission.

**Start with a small amount.** Restore the wallet once from your paper seed, and send more only when
its first address is the same. Report security problems privately, as [SECURITY.md](SECURITY.md) says.

Sparrow, on another computer, keeps a watch-only copy of the wallet, builds the transactions and
broadcasts them.

## Why

A common way to sign offline is a spare laptop running Bitcoin Core with its network cable
unplugged. Permafrost does the same on a small phone. Its signatures come from Bitcoin Core's
libsecp256k1, and all of its Bitcoin and signing code is in this repository and built from source;
the PSBT and transaction code is a pruned copy of ACINQ's bitcoin-kmp. You roll your seed with
dice, so the phone never generates it, and the stored wallet is locked to the phone's StrongBox
secure element and screen lock.

## Small enough to check

Every part of a wallet is something you have to trust or check, so Permafrost has few.
[Dependencies](docs/DEPENDENCIES.md#check-it-yourself) has the commands that repeat the counts.

| | At `v1.0.2` |
|---|---|
| **Libraries in the app** | One, Kotlin's standard library. No AndroidX, Compose or Google Play services; no analytics, ads or crash reporting. |
| **Permissions** | Three: the camera, the screen-lock prompt, and hiding other apps' overlays. No network permission. |
| **Running parts** | One activity. No background service, broadcast receiver or content provider. |
| **Signing** | The checks and the signer are 1,907 lines, in a module of their own that calls no Android API. |
| **Signatures** | Made by Bitcoin Core's libsecp256k1, unmodified. A test compares every file of it with the original. |
| **All the source** | 26,817 lines besides libsecp256k1, the QR reader and the Bitcoin code included. |
| **The APK** | 1.9 MB. |
| **Downloads** | The build fetches 362 files, and each is pinned by its SHA-256. One wrong byte stops it. |
| **Tests** | 1,125 unit tests. On an emulator, against a private Bitcoin Core 32.1 network, the app signed 9 transactions exactly as Core signs them, byte for byte, and refused the 8 it should. On a phone, with Sparrow, `v1.0.0-rc4` made payments on testnet and mainnet, and a wallet with coins in it came back from its words after a duress wipe. |

**Eight AI models reviewed it:**
- Gemini 4 Neon, Kimi K3.1 Pro, GPT-6.3 Astra, Grok 4.7, DeepSeek V4.1 Flash (uncensored), Claude
  Opus 5.5 and Claude Fable 5.2 each reviewed `v1.0.0-rc2` in eight parts: signing, secrets, inputs
  and the build, tests, docs, structure, the threat model, and earlier fixes.
- Claude Opus 5.6 checked their findings against the code, and the ones that held shaped
  `v1.0.0-rc3`.
- Claude Opus 5.6, GPT-6.3 Astra and Claude Fable 5.2 then reviewed `v1.0.0-rc3` before its release.
- `v1.0.0-rc4` has new screens. Claude Opus 5.6 built them and, in a separate session, reviewed the
  ones that sign.
- GPT-6.3 Astra reviewed `v1.0.0`. It found one medium and eight low-priority issues, none of which
  changes what is signed. `v1.0.1` settles eight of them. The ninth needs a failure that happens for
  about 1 address in 2^127.
- Claude Opus 5.6, GPT-6.3 Astra, Grok 4.7, Gemini 4 Neon and Kimi K3.1 Pro each reviewed `v1.0.1`;
  Kimi's review was stopped before its end. Nothing they found changes what is signed. Three of them
  found the same bug: if the phone's storage failed during a duress unlock, an error showed in place
  of the throwaway wallet until the next try. `v1.0.2` fixes it.

No human auditor has reviewed it, and you still trust the phone, its system and the build tools.
[Security model](docs/SECURITY-MODEL.md) lists the limits.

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
- Show balances or past payments: it never sees the blockchain. Sparrow does.

## What isn't supported

Other signers have some of these. They could be added, but each is more code to check, so Permafrost
leaves them out.

| | What Permafrost has instead |
|---|---|
| **Several wallets at once** | One wallet: one seed, with one passphrase or none. For another seed, or the same seed with another passphrase, delete the wallet and import again. [Accounts](docs/ACCOUNTS.md) keep coins apart within one wallet. |
| **Multisig wallets** | Single signature. It can pay a multisig address. |
| **Taproot, BIP-49 and BIP-44 wallets** | Native SegWit (BIP-84). It can pay the other types. |
| **Transactions shared with others** (coinjoin, payjoin) | Every input must be a coin of the open wallet. |
| **Signing messages, silent payments** | Ordinary payments, as PSBTs. |
| **Other forms of a seed** (SeedQR, SLIP-39 shares, BIP-85 child seeds, other word lists) | 12 or 24 English BIP-39 words, typed in. |
| **USB, NFC or files** | QR codes, both ways. |

## Docs

To use it:
- [User guide](docs/USER-GUIDE.md): the phone, a seed from dice, setup, import, pairing with
  Sparrow, signing, refusals, backup and recovery.
- [Accounts and coin control](docs/ACCOUNTS.md): keeping coins apart, choosing which to send, and
  restoring accounts from the seed.
- [Build](docs/BUILD.md): build from source, sign with your own key, verify, install. Release tags,
  from `v1.0.0-rc3` on, are signed by the key `4553 C2FD 43AD 4AD8 F205 BF2C 9FCD E295 C12A 0B6C`.

To judge it:
- [Security model](docs/SECURITY-MODEL.md): keys at rest and in memory, sessions, what you trust,
  known limits, how it is tested.
- [Signing checks](docs/SIGNING-CHECKS.md): everything checked before a signature leaves the phone.
- [The phone test](phone-test/README.md): a script that drives the app on a real phone and compares
  every signature, byte for byte, with the known one. It erases what Permafrost holds.
- [Architecture](docs/ARCHITECTURE.md): a map of the code, its size, and where to start reading.
- [Dependencies](docs/DEPENDENCIES.md): the one library in the app, the code copied into this
  repository, what the build downloads, and how to check all three.

To change it:
- [Development](docs/DEVELOPMENT.md): setting up, the tests, and the rules that keep it small.

## Screenshots

The pictures come from a test build with test data, since the app blocks screenshots. The test seed
is public: never send coins to it.

| | | |
|---|---|---|
| ![Home screen with the wallet's name, network and fingerprint, and an Open wallet button](docs/images/home.png)<br>Home | ![Wallet screen with the wallet's facts, its menu and a Sign a transaction button](docs/images/wallet.png)<br>The wallet | ![Review with the amount sent, the address it goes to, the network fee and the total](docs/images/review.png)<br>The review |
| ![Review with a red warning on the network fee, and a Sign with high fee button](docs/images/high-fee.png)<br>A high fee | ![Page saying Permafrost won't sign this, with the reason and the address it is about](docs/images/refusal.png)<br>A refusal | ![Signed transaction shown as an animated QR code with its part number](docs/images/signed.png)<br>Signed |

<details>
<summary>Setup and unlock</summary>

| | | |
|---|---|---|
| ![First page of setup, with the ways to lose the stored wallet](docs/images/before-you-start.png)<br>Before you start | ![Second page of setup, with the app password typed twice](docs/images/passwords.png)<br>App password | ![Unlock screen with one password field](docs/images/unlock.png)<br>Unlock |
| ![Unlock screen with the wrong password message under the field](docs/images/wrong-password.png)<br>Wrong password | ![Home screen with no wallet yet, with Import wallet and the way to a missing last word](docs/images/home-empty.png)<br>No wallet yet | ![Screen saying the stored wallet can't be opened any more, with a Start over button](docs/images/key-lost.png)<br>Key lost |

</details>

<details>
<summary>Import</summary>

| | | | |
|---|---|---|---|
| ![Import screen with 12 or 24 words, testnet and the highest account number](docs/images/import-options.png)<br>Import options | ![Numbered seed words over the app's own keyboard, with three suggestions](docs/images/seed-words.png)<br>Seed words | ![Seed words that don't form a valid seed, and a note to tap the wrong one](docs/images/wrong-word.png)<br>A wrong word | ![Two passphrase fields that don't match, with the message under the second](docs/images/passphrase.png)<br>Passphrase |

</details>

<details>
<summary>Wallet and signing</summary>

| | | | |
|---|---|---|---|
| ![Home screen with a passphrase typed under the wallet's fingerprint](docs/images/open-passphrase.png)<br>Passphrase at opening | ![Watch-only descriptor as a QR code, with the steps in Sparrow and an address to compare](docs/images/export.png)<br>Export to Sparrow | ![List of receive addresses with their index numbers](docs/images/addresses.png)<br>Addresses | ![One receive address as a QR code, with its text and derivation path](docs/images/address.png)<br>One address |
| ![Camera view scanning an animated QR code, with progress below](docs/images/scan.png)<br>Scanning | ![Scan screen saying the code was lost, with the progress so far](docs/images/scan-stopped.png)<br>Scan stopped | ![List of accounts with the one in use marked](docs/images/accounts.png)<br>Accounts | ![First of two questions before an account is removed](docs/images/remove-account.png)<br>Remove an account |

</details>

<details>
<summary>Settings and tools</summary>

| | | | |
|---|---|---|---|
| ![Settings screen with four rows, and Delete wallet alone at the bottom](docs/images/settings.png)<br>Settings | ![Change password page with a warning to keep passwords different](docs/images/change-password.png)<br>Change password | ![List of times the screen can stay on, with the one in use ticked](docs/images/keep-screen-on.png)<br>Keep screen on | ![Question before the wallet is deleted, with a field for the app password](docs/images/delete-wallet.png)<br>Delete wallet |
| ![List of possible last words for a seed](docs/images/last-word.png)<br>Last word | ![Word entry for checking the paper backup against the wallet](docs/images/check-backup.png)<br>Check the backup | ![About screen with the two hashes to compare, then what the build was made from](docs/images/about.png)<br>About |  |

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
