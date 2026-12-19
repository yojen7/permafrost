# Design: a Bitcoin Core-style offline signer on a phone

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/` unless they start with
`app/`.

## The model

The reference point is an offline computer running Bitcoin Core:
1. a networked computer builds an unsigned transaction;
2. the transaction is carried to the offline computer, which checks it and signs it with its own
   keys;
3. the signed transaction is carried back and broadcast.

Permafrost keeps that shape. Sparrow on the networked computer does step 1 and step 3. Permafrost on
the phone does step 2. QR codes do the carrying.

## Part by part

| An offline computer with Bitcoin Core | Permafrost | Where to check |
|---|---|---|
| libsecp256k1 for keys and signatures | The same library, at a pinned commit, built from source in this repository, unmodified (files the build doesn't read are left out) | `app/src/secp256k1/libsecp256k1/`, `app/src/secp256k1/libsecp256k1.tree`, `Libsecp256k1TreeTest` |
| RFC 6979 nonces, with low-R grinding (`CKey::Sign`) | The same grinding, done the way `CKey::Sign` does it: first without extra data, then with a little-endian counter, until R's first byte is below `0x80` | `app/src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Jni.kt`; compared byte for byte with Bitcoin Core ([TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md)) |
| Every signature verified before it is used (`CKey::Sign`) | Every signature verified twice before any leaves the phone: once inside the Bitcoin layer, and once against the hash the app works out again from the reviewed transaction | `domain/service/psbt/PsbtSigner.kt`; `app/src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/Crypto.kt` |
| Bitcoin Core's PSBT, transaction and sighash code (C++) | A pruned copy of ACINQ's bitcoin-kmp 0.34.1 (Kotlin), with stricter parsing. This is the main part that isn't Bitcoin Core's code. Every transaction and script of Bitcoin Core's test corpora reads and writes back unchanged, BIP-143's example pins its sighash, and its output is compared with Bitcoin Core's | `app/src/bitcoin-kmp/ABSORBED.md`; [TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md) |
| `walletprocesspsbt` signs the inputs it has keys for | Signs every input or none. Every input must be a coin of the open wallet (native SegWit, its key on the wallet's receive or change branch), and the whole transaction must pass the checks first | `domain/service/psbt/SigningGate.kt`; [SIGNING-CHECKS.md](SIGNING-CHECKS.md) |
| The wallet file, encrypted with a passphrase | A vault whose key is derived through an HMAC key in the phone's StrongBox secure element, usable only after the screen lock | `core/storage/`; [STRONGBOX.md](STRONGBOX.md) |
| No network: the cable is unplugged | No network permission in the manifest, and no trusted certificates in the network configuration | `app/src/main/AndroidManifest.xml`; `app/src/main/res/xml/network_security_config.xml` |
| Files on a USB stick | Animated QR codes (BC-UR) | `core/qr/` |
| Bitcoin Core builds and funds the transaction | Sparrow builds it; Permafrost checks it before signing | [SIGNING-CHECKS.md](SIGNING-CHECKS.md) |
| You build Bitcoin Core from source, or check a reproducible build | You build Permafrost from source and sign it with your own key | [BUILD-SIGN-INSTALL.md](BUILD-SIGN-INSTALL.md) |
| A descriptor wallet, any script type | One BIP-84 native SegWit wallet per vault, with numbered accounts (0 to 99) | [SECURITY-MODEL.md](SECURITY-MODEL.md) |

## Where it differs, and why

- **Sparrow builds the transaction, not Bitcoin Core.** A PSBT from another program is input to be
  checked, not trusted. So Permafrost:
  - checks every output against the five standard address types;
  - derives its own change addresses again from the seed rather than trusting the PSBT;
  - refuses a transaction of several inputs that doesn't carry every previous transaction (without
    them, the fee can't be checked);
  - shows a review that you confirm on the phone.

  [SIGNING-CHECKS.md](SIGNING-CHECKS.md) lists every check.
- **The Bitcoin layer is Kotlin, not Bitcoin Core's C++.** Android apps are written in Kotlin or
  Java. Bitcoin Core's wallet code can't be run in an app without carrying a large part of Bitcoin
  Core. The Kotlin layer was cut down to what signing a P2WPKH PSBT needs, and its output was
  compared with Bitcoin Core's byte for byte, on the known-answer kit and on regtest transactions
  ([TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md)).
- **QR instead of files.** A phone has a camera and a screen, and needs no cable or storage medium,
  which keeps the phone's USB and storage out of the signing path.
- **StrongBox is added.** The offline laptop has nothing like it. On the phone, the vault can only be
  opened with this phone's secure element and its screen lock, so a copy of the vault file alone
  can't be searched offline.
- **One wallet type.** One script type, one derivation scheme and one signature type mean fewer code
  paths to get wrong, and fewer to audit.

## The principles, as the code applies them

- **Verify, don't trust:**
  - every signature is verified before it leaves;
  - change is derived again from the seed;
  - amounts are checked against the previous transactions when there are several inputs;
  - the review and the signer run the same checks, so they can't disagree.
- **Minimal:**
  - one runtime library is downloaded;
  - three permissions;
  - one wallet type;
  - every feature MetroVault had and Permafrost doesn't need was removed, as listed in
    [SECURITY-MODEL.md](SECURITY-MODEL.md).
- **Open:** every line that touches a key is source in this repository, built by you.
- **No seed from the phone:** you make the seed with dice, and the app checks it.

## Not in 1.0: multisig

**What works today.** Permafrost holds one single-signature native SegWit wallet (BIP-84) per vault.
You can send from it to any of the five standard address types, including a multisig address
(P2SH or P2WSH).

**What doesn't.** Permafrost does not sign for multisig wallets:
- it can't export a multisig key (BIP-48), and it can't import a multisig wallet descriptor;
- it refuses any transaction that spends a multisig input, including one that also spends this
  wallet's own coins (`domain/service/psbt/SigningGate.kt`, check 3).

MetroVault's multisig was removed in commit `f97f462a`, which changed 94 files, deleting 11,384
lines and adding 259, tests included.

**What adding it would involve.** A future version could act as one cosigner of a native SegWit
multisig wallet (P2WSH, sorted keys, BIP-48):
1. you would export Permafrost's key to your coordinator;
2. you would import the finished wallet into Permafrost once, and check its first addresses against
   your other signers;
3. after that, Permafrost would sign only transactions that spend from that wallet and send change
   back to it.

Signing multisig without importing the wallet first would not be offered, because the signer
couldn't check where change goes. Before release, such a version would need:
- the descriptor parser and the signing checks reviewed;
- the Bitcoin Core comparison extended to multisig.
