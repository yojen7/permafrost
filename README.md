# Permafrost

Permafrost is an offline signing app for Bitcoin, and for Bitcoin only. It is an Android wrapper
around Bitcoin Core's signing library, libsecp256k1. Its signatures were compared byte for byte
with Bitcoin Core's own, on a known-answer kit and on regtest transactions
([docs/TESTING-AND-AUDITS.md](docs/TESTING-AND-AUDITS.md)).

With it, a small spare phone can do what an old offline laptop running Bitcoin Core does: hold a
seed and sign transactions. Sparrow, on another computer, builds the transactions and broadcasts
them. The two exchange transactions only as QR codes.

**What the phone needs:** Android 15 or later and a StrongBox secure element. Without them the app
refuses to run. "Spare phone" means one that meets both requirements, not any old phone.
[STRONGBOX.md](docs/STRONGBOX.md) explains how to check.

## How it differs from an offline laptop running Bitcoin Core

| | Offline laptop with Bitcoin Core | Permafrost |
|---|---|---|
| Keys and signatures | libsecp256k1 | libsecp256k1, built from source in this repository |
| Signature bytes | RFC 6979 nonces with low-R grinding | The same, as Bitcoin Core's `CKey::Sign` grinds; compared byte for byte ([TESTING-AND-AUDITS.md](docs/TESTING-AND-AUDITS.md)) |
| PSBT, transaction and BIP-32/39 code | Bitcoin Core's own (C++) | A pruned copy of ACINQ's bitcoin-kmp (Kotlin), tested against Bitcoin Core's vectors and Bitcoin Core itself |
| Who builds the transaction | Bitcoin Core | Sparrow; Permafrost checks it before signing ([SIGNING-CHECKS.md](docs/SIGNING-CHECKS.md)) |
| How transactions move | Files or a USB stick | QR codes only |
| Where the seed is kept | A wallet file, encrypted with a passphrase | An encrypted vault whose key needs this phone's StrongBox secure element and screen lock ([STRONGBOX.md](docs/STRONGBOX.md)) |
| Wallets | Any | One native SegWit wallet (BIP-84) per vault, with numbered accounts |

[DESIGN.md](docs/DESIGN.md) maps the two setups part by part.

## What it does, and what it doesn't

It does:
- import a seed of 12 or 24 English words, with an optional BIP-39 passphrase that is never saved;
- calculate the valid last words of a seed you made with dice ([SEED-FROM-DICE.md](docs/SEED-FROM-DICE.md));
- show the wallet's addresses;
- export the account's watch-only descriptor to Sparrow;
- read a PSBT from QR codes, review it, sign it, and show the signed PSBT as QR codes.

It doesn't:
- generate seeds, or show a seed after import;
- use the network: it has no network permission;
- support Taproot wallets, multisig, message signing, silent payments, BIP-44 or BIP-49 accounts, or
  saved passphrases;
- copy anything to the clipboard;
- allow screenshots or screen recording of its screens.

Signing is all or nothing. Every input must be a coin of the open wallet, and every output must pay
one of the five standard address types. Otherwise nothing is signed, and the review says why.
[SIGNING-CHECKS.md](docs/SIGNING-CHECKS.md) lists every check.

The app is always dark. It has no appearance settings.

## Key numbers

Measured at commit `9ded1fbd` (2026-12-16); file and line counts from `git archive 9ded1fbd`
(lines including comments and blank lines), unit tests from `a private test run`, release check
and APK size from `a private run folder`.

| | |
|---|---|
| Runtime libraries downloaded into the APK | 1: `org.jetbrains.kotlin:kotlin-stdlib` 2.5.0 (`a private run folder/out/releaseRuntimeClasspath.txt`) |
| The app's own code | 178 Kotlin and Java files, 22,853 lines (`app/src/main/java`), including the QR code reader and writer (`core/qr`, 50 files, 7,711 lines, of which ZXing's encoder and decoder, trimmed, are 6,404) |
| The Bitcoin layer (absorbed bitcoin-kmp) | 30 Kotlin files, 6,372 lines |
| The JNI wrapper and glue | 6 Kotlin and Java files (710 lines), plus 659 lines of C |
| libsecp256k1, unmodified | 66,572 lines of C and headers, built from source |
| JVM unit tests | 1,158, 0 failures (`a private test run`); 1,160, 0 failures in `testReleaseUnitTest` (`a private run folder`) |
| Release checks on the built APKs | 134 of 134 (`a private run folder`) |
| Release APK | 1,866,082 bytes, `arm64-v8a` only (`a private run folder`) |
| Permissions | 3: camera, the screen-lock prompt (`USE_BIOMETRIC`, used for the device credential only), and hiding other apps' overlays (`a private run folder/out/release-badging.txt`) |

## Screenshots

Taken on an emulator at commit `9ded1fbd` with public KAT test seeds (`K1` and `K3` testnet); see
[docs/TESTING-AND-AUDITS.md](docs/TESTING-AND-AUDITS.md#screenshots) for the capture method,
seeds and APK hash. The red debug banner on screenshots 01 and 04 appears on debug builds without
StrongBox and is absent from release builds.

| | | |
|---|---|---|
| ![First-run welcome](docs/images/rc1/01-first-run-welcome.png)<br>01. First-run welcome (debug banner at top) | ![Seed keyboard](docs/images/rc1/02-seed-keyboard.png)<br>02. Import: in-app BIP-39 seed keyboard | ![Published seed warning](docs/images/rc1/03-published-seed-warning.png)<br>03. Import: published example seed warning (`K1`) |
| ![Unlock](docs/images/rc1/04-unlock.png)<br>04. Unlock screen (debug banner at top) | ![Wallet details](docs/images/rc1/05-wallet-details.png)<br>05. Wallet details (`K3` testnet, `m/84'/1'/0'`, `A379DFA9`) | ![Account export QR](docs/images/rc1/06-account-export-qr.png)<br>06. Export to Sparrow: QR and `wpkh(...)` descriptor |
| ![PSBT review](docs/images/rc1/07-psbt-review.png)<br>07. Transaction review (`kat-02`: verified fee, `CHANGE #2`) | ![Refusal](docs/images/rc1/08-refusal.png)<br>08. Refusal (`kat-05`: missing previous transactions, unverified fee) | ![Signed PSBT QR](docs/images/rc1/09-signed-psbt-qr.png)<br>09. Signed PSBT as animated `ur:crypto-psbt` QR |
| ![Check paper backup](docs/images/rc1/10-check-paper-backup.png)<br>10. Check paper backup: match shown, words wiped | ![Settings](docs/images/rc1/11-settings.png)<br>11. Settings: security, tools, delete wallet, About (`0.1.0`) | |

## Reading order

**To understand it:**
1. [WHY-THIS-EXISTS.md](docs/WHY-THIS-EXISTS.md): the problem, and a property-by-property comparison
2. [DESIGN.md](docs/DESIGN.md): the design compared with a Bitcoin Core-based offline signer
3. [ARCHITECTURE.md](docs/ARCHITECTURE.md): the parts and how they connect
4. [CODE-AND-DEPENDENCIES.md](docs/CODE-AND-DEPENDENCIES.md): sizes, structure, supply chain
5. [SECURITY-MODEL.md](docs/SECURITY-MODEL.md): keys at rest and in memory, sessions, the screen
6. [STRONGBOX.md](docs/STRONGBOX.md): how the secure element is used
7. [SIGNING-CHECKS.md](docs/SIGNING-CHECKS.md): everything checked before a signature leaves
8. [QUANTUM.md](docs/QUANTUM.md): what is exposed to a future quantum computer
9. [TESTING-AND-AUDITS.md](docs/TESTING-AND-AUDITS.md): what was tested and audited, and how
10. [KNOWN-RISKS.md](docs/KNOWN-RISKS.md): known limits, and a checklist for your own process

**To set it up, in order:**
1. [STRONGBOX.md](docs/STRONGBOX.md): check the phone
2. [BUILD-SIGN-INSTALL.md](docs/BUILD-SIGN-INSTALL.md): build, sign with your own key, install
3. [SEED-FROM-DICE.md](docs/SEED-FROM-DICE.md): make a seed
4. [PASSPHRASE.md](docs/PASSPHRASE.md): if you use a passphrase
5. [COMPANION-SETUP.md](docs/COMPANION-SETUP.md): Sparrow, your own node, the signing round trip
6. [BACKUP-AND-RECOVERY.md](docs/BACKUP-AND-RECOVERY.md): checking the backup, and what to do after a loss
7. [KNOWN-RISKS.md](docs/KNOWN-RISKS.md): your own checklist

## Building

Build it yourself and sign it with your own key. [BUILD-SIGN-INSTALL.md](docs/BUILD-SIGN-INSTALL.md)
has the full steps.

```bash
# Debug build: app ID io.github.yojen7.permafrost.debug, with a "DEBUG BUILD" banner. On a
# device without StrongBox (an emulator) its key is not in StrongBox, and the banner says so.
./gradlew assembleDebug

# Release build: the signing key comes from keystore.properties, or from the KEYSTORE_PATH,
# KEYSTORE_PASSWORD, KEY_ALIAS and KEY_PASSWORD environment variables (app/build.gradle.kts).
./gradlew assembleRelease
```

## Origin

Permafrost is a modified version of
[MetroVault](https://github.com/gorunjinian/MetroVault), by Gorun Jinian. yojen7 changed it,
starting on 2026-12-11, from MetroVault commit `44d806a`. Every change is a commit in this
repository after that one. `NOTICE` says the same.

- The app ID is `io.github.yojen7.permafrost`, so Permafrost installs beside MetroVault and shares
  no data with it.
- The Kotlin packages are `io.github.yojen7.permafrost`. The absorbed Bitcoin and secp256k1 code
  is under `.btc` and `.secp256k1`.
- The features removed from MetroVault, with the reason for each, are listed in
  [SECURITY-MODEL.md](docs/SECURITY-MODEL.md), "What was removed".

## License

Permafrost is free software under the GNU General Public License, version 3
or (at your option) any later version (`GPL-3.0-or-later`). The full text is
in [LICENSE.txt](./LICENSE.txt). It comes with no warranty, to the extent
permitted by applicable law (sections 15 and 16 of the license).

The one runtime library the build downloads into the APK is the Kotlin standard library
(`kotlin-stdlib`, Apache License, Version 2.0). The app shows no list of notices: this section and
[NOTICE](./NOTICE) are the notices.

Permafrost's Bitcoin layer comes from ACINQ's [bitcoin-kmp](https://github.com/ACINQ/bitcoin-kmp)
0.34.1 (Apache License 2.0, [LICENSE-APACHE-2.0.txt](./LICENSE-APACHE-2.0.txt)). Its source is
absorbed into `app/src/bitcoin-kmp`: pruned, changed for Permafrost and compiled with the app, and
no ACINQ binary is downloaded. `app/src/bitcoin-kmp/ABSORBED.md` maps every file to its upstream
path and records how it was changed.

The wrapper for elliptic-curve operations comes from ACINQ's
[secp256k1-kmp](https://github.com/ACINQ/secp256k1-kmp) 0.26.0 (Apache License 2.0). It is absorbed
into `app/src/secp256k1` and changed for Permafrost (`app/src/secp256k1/ABSORBED.md`). It is built
with the app, together with Bitcoin Core's [libsecp256k1](https://github.com/bitcoin-core/secp256k1)
(MIT License, [LICENSE-MIT-libsecp256k1.txt](./LICENSE-MIT-libsecp256k1.txt)), whose source is
there unmodified. The few pieces of vaultovich the app still uses are carried in
`domain/bitcoin/carried` under vaultovich's Apache License 2.0
([LICENSE-APACHE-2.0.txt](./LICENSE-APACHE-2.0.txt), [NOTICE](./NOTICE)).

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
