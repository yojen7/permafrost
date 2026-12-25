# Architecture

A map of the code, for someone who wants to read or check it. [SECURITY-MODEL.md](SECURITY-MODEL.md)
says what it protects, and [SIGNING-CHECKS.md](SIGNING-CHECKS.md) what it checks before signing.

## The map

```mermaid
flowchart TB
  SP["Sparrow,<br/>on another computer"]
  subgraph APP["Permafrost"]
    QR["QR codes<br/>core/qr"]
    UI["Screens<br/>feature, navigation, core/ui"]
    WAL["The open wallet<br/>domain, data"]
    VAULT["The vault<br/>core/storage, core/crypto"]
    subgraph SIGNER[":signer"]
      SIG["Checks and signing<br/>signer"] --> BTC["Bitcoin code<br/>btc"] --> SECP["libsecp256k1<br/>in C"]
    end
  end
  SB["StrongBox<br/>and the screen lock"]
  SP -- "unsigned PSBT, by camera" --> QR
  QR -- "signed PSBT, on screen" --> SP
  QR <--> UI
  UI -- "PSBT and the wallet's key" --> SIGNER
  UI --> WAL --> VAULT --> SB
```

The app is an onion. The signing module is the core: it takes the bytes of a PSBT and one wallet's
key, and gives back a signed PSBT or a refusal. It keeps nothing between calls, and knows nothing of
screens, storage, passwords, threads or Android. Everything else is a layer around it.

**One line is enforced by the compiler:** `:signer` can't see the app, and the app sees only what
the module makes public: `Signer`, its one way in, and the Bitcoin code beneath. The checks
themselves are out of its reach. Inside the app, the layers are a convention.

## The parts

App paths are under `app/src/main/java/io/github/yojen7/permafrost/`. Lines include comments and
blank lines, at `v1.0.0-rc4`.

| Part | Where | Files | Lines | What it does |
|---|---|---:|---:|---|
| **Signing** | `signer/src/main/` | 19 | 1,902 | Reads a PSBT, runs every check, signs all inputs or none |
| **Bitcoin code** | `signer/src/bitcoin-kmp/` | 30 | 4,087 | PSBTs, transactions, scripts, BIP-32 keys, the BIP-39 words |
| **Bridge to C** | `signer/src/secp256k1/java/`, `jni/` | 8 | 825 | The 13 native calls |
| **libsecp256k1** | `signer/src/secp256k1/libsecp256k1/` | 59 | 33,131 | Bitcoin Core's signature library, unmodified |
| Vault | `core/storage/`, `core/crypto/` | 18 | 1,985 | The encrypted file, passwords, the StrongBox key, decoy and duress |
| Wallet | `domain/`, `data/` | 24 | 1,962 | The open wallet, its accounts, addresses and passphrase |
| Screens | `app/`, `navigation/`, `feature/`, `core/ui/`, `core/util/` | 60 | 8,570 | Everything you see, and closing it when the app locks |
| QR | `core/qr/` | 50 | 6,414 | The camera, animated codes, and ZXing's reader and writer (5,077) |
| Background work | `core/run/` | 6 | 1,038 | Runs slow work off the screen's thread, and cancels it |

[DEPENDENCIES.md](DEPENDENCIES.md) says where the borrowed parts come from.

## Follow a transaction

1. **Scan.** `core/qr/QrScannerView.kt` reads camera frames, `core/qr/QRFrameAssembler.kt` joins an
   animated code, and `domain/service/scan/ScanPayloadClassifier.kt` lets a PSBT through, and
   nothing else.
2. **Review.** `feature/transaction/ScanPSBTViewModel.kt` calls `Signer.review`. It parses the
   bytes, works out which outputs are yours by deriving them again from your key, and asks
   `signer/internal/SigningGate.kt` whether to refuse. `ReviewView.kt` shows the transaction, or
   `RefusalView.kt` why it won't be signed.
3. **Sign.** `Signer.sign` starts over from the same bytes and asks `SigningGate` again. Then
   `signer/internal/PsbtSigner.kt` derives each key, signs, and verifies every signature before any
   leaves the module.
4. **Show.** `core/qr/PSBTQREncoder.kt` turns the signed PSBT into QR codes, for `SignedView.kt`.

## Follow a password

1. `feature/auth/UnlockScreen.kt` hands what you typed to `core/storage/Vault.kt`.
2. `VaultAuthentication.kt` stretches it (PBKDF2), then asks StrongBox to mix in a key that never
   leaves it. The system asks for your screen lock first, every time.
3. `VaultCrypto.kt` tries the result on each of the vault file's three slots.
4. The slot that opens becomes the session (`Sessions.kt`), and `domain/Wallet.kt` loads the wallet
   from it. Nothing above the storage code can ask whether that is the main, the decoy or the duress
   vault.
5. Leaving the app ends the session: the keys are wiped, and every screen that needed them closes
   (`navigation/ScreenStack.kt`).

## Where to start reading

The code that can lose money is small. In this order:

1. `signer/src/main/java/io/github/yojen7/permafrost/signer/Signer.kt`, the way in.
2. `signer/internal/SigningGate.kt`, what is refused, and `SingleSigSigningScope.kt`, whose coin is
   whose.
3. `signer/internal/PsbtSigner.kt`, how a signature is made and checked.
4. `core/storage/Vault.kt`, how the seed is kept.
