# Architecture

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/` unless they start with
`app/`.

## The whole setup

```mermaid
flowchart LR
  subgraph PHONE["Dedicated phone: Android 15 or later, StrongBox, screen lock"]
    subgraph APP["Permafrost: one process, no network permission"]
      UI["UI: Android Views<br/>unlock, import, review, signed QR"]
      DOM["Domain<br/>wallet, signing checks, signer"]
      RUN["core/run<br/>the app's own small task runtime"]
      QRC["QR: ZXing 3.5.4, trimmed<br/>BC-UR, rewritten from bcur-kotlin"]
      BK["Bitcoin layer: absorbed bitcoin-kmp<br/>PSBT, transactions, sighash, BIP-32, BIP-39 words"]
      JNI["JNI wrapper and C glue<br/>from secp256k1-kmp 0.26.0, trimmed"]
      LIB["libsecp256k1<br/>Bitcoin Core's C library, built from source, unmodified"]
      VAULT[("Vault file<br/>3 slots, AES-256-GCM")]
    end
    KS["Android Keystore"]
    SB["StrongBox secure element<br/>HMAC key permafrost.device.v1<br/>screen lock for every use"]
    CAM["Camera"]
    SCR["Screen"]
  end
  subgraph PC["Companion computer"]
    SP["Sparrow<br/>watch-only wallet, builds PSBTs"]
  end
  subgraph NODE["Your own node, separate machine"]
    BC["Bitcoin Core full node"]
    IDX["Electrum server, for example Fulcrum"]
  end
  UI --> DOM
  DOM --> RUN
  DOM --> BK --> JNI --> LIB
  DOM --> QRC
  DOM --> VAULT
  VAULT -. "vault key derived through" .-> KS --> SB
  CAM --> QRC
  QRC --> SCR
  SP -- "unsigned PSBT, animated QR" --> CAM
  SCR -- "signed PSBT, animated QR" --> SP
  SP --> IDX --> BC
  BC --> NET(("Bitcoin network"))
```

**The same in words:**
- Inside the phone, the UI calls the domain layer. The domain layer calls the Bitcoin layer, which
  calls libsecp256k1 through the JNI wrapper.
- The vault's key is derived through an HMAC key in StrongBox, which the Android Keystore reaches.
- QR codes are the only channel to Sparrow: the camera reads the unsigned PSBT, and the screen shows
  the signed one.
- Sparrow reads balances from your own server, which indexes your own Bitcoin Core node.

## The layers

Measured at commit `9ded1fbd` (2026-12-16) from `git archive 9ded1fbd`, in lines of source
including comments and blank lines (newline count, as `wc -l`).

| Layer | Path | Files | Lines | What it does |
|---|---|---|---:|---|
| App entry | `app/` | 4 | 399 | The activity, start-up and the vault's single instance |
| Navigation | `navigation/` | 5 | 510 | The screen stack, and the session gate that closes every screen needing a session when it ends |
| Features | `feature/` | 30 | 4,475 | Unlock and setup, home, settings, import, wallet and paper-backup check screens, and the sign flow (scan, review, signed QR) |
| Domain | `domain/` | 40 | 3,951 | The wallet, passphrases, the paper-backup check, the signing checks and the signer, address and fee logic, and the few pieces carried from vaultovich |
| Data | `data/` | 10 | 1,065 | Models, the wallet repository, refusal texts |
| Storage | `core/storage/` | 11 | 1,606 | The vault file, its encryption, the StrongBox key and the screen-lock prompt |
| Crypto helpers | `core/crypto/` | 4 | 515 | PBKDF2, HMAC and HKDF, and the session's seed cache |
| Task runtime | `core/run/` | 6 | 1,053 | The app's own small replacement for kotlinx.coroutines |
| QR | `core/qr/` | 50 | 7,711 | The camera reader, frame assembly, UR, and ZXing's QR encoder and decoder, trimmed (6,404 lines) |
| UI parts | `core/ui/`, `core/util/` | 18 | 1,568 | Text fields for secrets, the seed keyboard, dialogs, keep-awake and build facts |
| Bitcoin layer | `app/src/bitcoin-kmp/commonMain/` | 30 | 6,372 | PSBT, transactions, scripts, sighash, BIP-32 keys, the BIP-39 word list |
| JNI wrapper | `app/src/secp256k1/java/` | 6 | 710 | The Kotlin and Java side of the native calls: 13 native functions |
| JNI glue | `app/src/secp256k1/jni/` | 2 | 659 | The C side, which wipes every secret it copies |
| libsecp256k1 | `app/src/secp256k1/libsecp256k1/` | 142 | 64,751 (C and headers) | Bitcoin Core's library, unmodified |

## Trust boundaries

- **The QR codes.** Everything read from the camera is untrusted input. The scanner accepts PSBTs
  only, and the PSBT parser refuses trailing or malformed data. Every PSBT then goes through the
  signing checks ([SIGNING-CHECKS.md](SIGNING-CHECKS.md)).
- **The screen.** What the phone shows is what is signed: the review and the signer run the same
  checks on the same PSBT (`domain/service/psbt/SigningGate.kt`).
- **The vault file.** It sits in the app's private storage. Its contents can't be read without the
  app password, the screen lock and this phone's StrongBox key ([STRONGBOX.md](STRONGBOX.md)).
- **The JNI boundary.** Secrets cross into native code as arrays. The C glue wipes every copy it
  makes, on every return path (`app/src/secp256k1/jni/`). The Kotlin side owns and wipes its own
  arrays ([SECURITY-MODEL.md](SECURITY-MODEL.md)).
- **The operating system.** The keystore, the screen-lock prompt, the camera, the keyboard and the
  Java crypto providers belong to the OS, which you choose and trust ([KNOWN-RISKS.md](KNOWN-RISKS.md)).

## Unlocking

```mermaid
sequenceDiagram
  participant U as You
  participant A as Permafrost
  participant K as Keystore and StrongBox
  participant V as Vault file
  U->>A: app password
  A->>A: PBKDF2-HMAC-SHA256, 600,000 iterations
  A->>K: HMAC-SHA256 under the StrongBox key
  K->>U: screen-lock prompt
  U->>K: PIN or password
  K->>A: HMAC result
  A->>A: HKDF to a key for each of the 3 slots
  A->>V: try to decrypt each slot (AES-256-GCM)
  V->>A: the slot that opens: a wallet, a decoy or a duress vault
```

If no slot opens, the attempt counts as a wrong password. The tenth wrong password since the last
main unlock wipes everything. The StrongBox key is deleted first, then the files
(`core/storage/Vault.kt`, `MAX_FAILURES = 10`).

## Signing

```mermaid
sequenceDiagram
  participant S as Sparrow
  participant A as Permafrost
  participant L as libsecp256k1
  S->>A: unsigned PSBT (animated QR)
  A->>A: parse strictly; refuse PSBT v2
  A->>A: the signing checks, then the review
  A->>A: you tap Sign; the same checks run again
  A->>L: sign each input (RFC 6979, low-R grind)
  L->>A: signature
  A->>L: verify each signature against the reviewed hash
  A->>S: signed PSBT (animated QR)
```
