# Signing checks

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/` unless they start with
`app/`.

Permafrost signs a PSBT only when every check below passes. It then signs every input, or none.
- **The same checks, twice:** they run once before the review offers Sign, and again on the same
  PSBT when you tap Sign, so the review and the signer can't disagree
  (`domain/service/psbt/SigningGate.kt`).
- **When a check fails:** the review is titled "Permafrost won't sign this", it says why and names
  the inputs or outputs, and Sign is disabled.

## The flow

```mermaid
flowchart TD
  A["Camera frames"] --> B["Assemble the UR parts"]
  B --> C{"A PSBT?<br/>base64, hex, ur:crypto-psbt,<br/>ur:psbt, ur:bytes"}
  C -- no --> R0["Not read: the scanner takes PSBTs only"]
  C -- yes --> D{"PSBT version 0?"}
  D -- "any other" --> R1["Not read, with its own sentence"]
  D -- yes --> P{"Parses strictly?"}
  P -- no --> R2["Not read: it may be damaged<br/>or of an unsupported version"]
  P -- yes --> G1{"1. Silent-payment fields?"}
  G1 -- yes --> RX["Refused at the review:<br/>reason shown, Sign disabled"]
  G1 -- no --> G2{"2. A message-signing request?"}
  G2 -- yes --> RX
  G2 -- no --> G3{"3. An input that isn't P2WPKH?"}
  G3 -- yes --> RX
  G3 -- no --> G4{"4. Keys of this seed for the other network?"}
  G4 -- yes --> RX
  G4 -- no --> G5{"5. Each input: finalized, Taproot fields,<br/>not this wallet's coin, sighash not ALL?"}
  G5 -- yes --> RX
  G5 -- no --> G6{"6. Each output: not one of 5 address types,<br/>a false change claim, this wallet's<br/>address index 2,000 or more?"}
  G6 -- yes --> RX
  G6 -- no --> G7{"7. Can never be valid?"}
  G7 -- yes --> RX
  G7 -- no --> G8{"8. Several inputs without every<br/>previous transaction?"}
  G8 -- yes --> RX
  G8 -- no --> REV["Review: amount sent, fee, outputs with badges,<br/>inputs, size, fee rate, locktime"]
  REV --> W{"Fee over 10% of what is sent<br/>or over 1,000 sat/vB?"}
  W -- yes --> WARN["Red warning; Sign still allowed"]
  W -- no --> S
  WARN --> S{"You tap Sign"}
  S -- Cancel --> END0["Nothing signed"]
  S -- Sign --> GATE2["The same checks, again"]
  GATE2 --> POL["Per input: P2WPKH paying the key,<br/>SIGHASH_ALL, previous transaction matches"]
  POL --> SIG["Sign each input: libsecp256k1 ECDSA,<br/>RFC 6979, low-S, low-R grinding as Bitcoin Core"]
  SIG --> VER{"Every signature verifies<br/>against the reviewed hash?"}
  VER -- no --> END1["Signing failed: nothing released"]
  VER -- yes --> WIPE{"Wallet wiped meanwhile?"}
  WIPE -- yes --> END2["Refused; signatures zeroed"]
  WIPE -- no --> OUT["Signed PSBT as ur:crypto-psbt frames"]
```

## Before the checks: reading the QR codes

- **PSBTs only.** The scanner accepts base64 or hex text, `ur:crypto-psbt`, `ur:psbt` and
  `ur:bytes`, and nothing else (`domain/service/scan/ScanPayloadClassifier.kt`).
- **PSBT version 0 only.** Sparrow writes version 0. Bitcoin Core 32.1's `createpsbt` and
  `walletcreatefundedpsbt` write version 2 by default. A version 2 PSBT is refused at the scanner:
  "This is a version 2 PSBT. Permafrost reads version 0 only: export it as version 0 (in Bitcoin
  Core, psbt_version=0)."
- **Strict parsing.** Every key and value of the PSBT must be read in full, with no trailing bytes,
  and public keys, sizes and BIP-32 depths are checked
  (`app/src/bitcoin-kmp/commonMain/kotlin/io/github/yojen7/permafrost/btc/psbt/Psbt.kt`). A PSBT
  that doesn't parse is not read: "This PSBT couldn't be read. It may be damaged or of an
  unsupported version." The signer, which parses again, says "Couldn't read this PSBT, so nothing
  was signed."
- **No message signing.** A PSBT carrying the BIP-322 message field is refused at the scanner:
  "This PSBT is a message-signing request (BIP-322). Permafrost doesn't sign messages."
- **Anything else** gets "This QR code doesn't hold a transaction to sign.", which never says what
  the QR code held, since that could be a secret.

## The checks, in order

From `domain/service/psbt/SigningGate.kt`:

1. **Silent-payment fields** (BIP-375, BIP-376) on any input or output.
2. **The shape of a message-signing request** (BIP-322).
3. **An input that isn't native SegWit (P2WPKH)**, or that doesn't say what it spends. This
   refuses Taproot, multisig and legacy inputs. Permafrost can size and check only P2WPKH inputs.
4. **Keys of this seed for the other network:** a testnet PSBT shown to a mainnet wallet, or the
   reverse. A transaction carries no network tag, so the coin type in the key paths is what decides.
5. **Each input**, every one of which must be a coin of this wallet:
   - not already finalized;
   - no Taproot field (BIP-371 key types `0x13` to `0x18`, read in any encoding);
   - its key derivation names exactly one key of this seed, on the wallet's receive or change
     branch, and the coin pays that key;
   - no sighash type other than `SIGHASH_ALL`.
6. **Each output:**
   - it must be one of the five address types: P2PKH, P2SH, P2WPKH, P2WSH, or P2TR with exactly a
     32-byte program (`domain/service/psbt/OutputAddressRule.kt`);
   - an output the PSBT claims as this wallet's must really derive from this wallet's keys: change
     is derived again from the seed, not trusted from the PSBT;
   - an output that pays this wallet at an address index of 2,000 or more is refused
     (`domain/service/psbt/AddressIndexBound.kt`).
7. **A transaction that can never be valid** (`domain/service/psbt/TransactionValidity.kt`).
8. **Several inputs without every previous transaction** (`domain/service/psbt/FeeVerification.kt`).
   - With several inputs, a signature commits only to its own input's amount. Without the other
     inputs' previous transactions, the fee can't be checked. This is the BIP-143 fee attack,
     CVE-2020-14199.
   - With a single input, its one signature commits to the only amount there is, so the witness
     UTXO is enough.
   - Sparrow leaves the previous transactions out over QR unless the keystore is a Jade or a Krux
     ([COMPANION-SETUP.md](COMPANION-SETUP.md)).
   - There is no override.

### The output rule

What is refused:
- a segwit version 1 output that isn't 32 bytes long (it starts `bc1p`, like Taproot);
- any output of segwit version 2 to 16: no consensus rule protects them yet, so anyone can spend
  them. Version 2 starts `bc1z`; versions 3 to 16 start with other characters;
- `OP_RETURN` with any amount;
- bare multisig, bare public keys and every other bare script.

The review shows such an output as a non-standard script or as unknown, never as an address.

### Change and the 2,000-address bound

- **The bound:** the app knows indexes 0 to 1,999 on each branch, receive and change
  (`domain/service/util/WalletConstants.kt`, `SINGLE_SIG_ADDRESS_GAP = 2000`). The Addresses screen
  shows no more, and an output that pays the wallet further out is refused. Your other wallets may
  never look that far for those coins.
- **Inputs further out are fine.** An input at a far index is a coin of this wallet, and is signed:
  the regtest case X5 spent receive index 1,000,005, byte-equal to Bitcoin Core.

### Taproot

- **Taproot inputs are refused**, by check 3 and by check 5.
- **Paying to a Taproot address is allowed**, if the output is exactly a 32-byte segwit version 1
  program. Your own change still goes to your P2WPKH addresses, because the wallet has no other
  kind.
- **No Schnorr signatures:** the app signs with ECDSA only.

[QUANTUM.md](QUANTUM.md) says what each address type exposes.

## The review

The review shows:
- **the amounts:** what is being sent, the network fee and the total;
- **every output,** with its address and a "CHANGE #n" or "RECEIVE #n" badge for the wallet's own;
- **the details:** every input, the size, the fee rate and a non-zero locktime.

**Fee warnings:**
- A fee over 10% of what is sent (or of the outputs' total, when nothing is sent to anyone
  else), or over 1,000 sat/vB, shows a red warning. You can still sign
  (`feature/transaction/components/PSBTUtils.kt`).
- When the fee can't be verified, the labels say "(unverified)".

**A send to yourself** says "Only the fee leaves this wallet."

**Number format:** amounts, rates and dates always use the US number format, whatever the phone's
region.

## Signing, and verifying before release

1. **The per-input policy** runs again: a P2WPKH input paying the key, `SIGHASH_ALL`, and its
   previous transaction when there are several inputs (`domain/bitcoin/carried/SignPolicy.kt`).
2. **Each input is signed** by libsecp256k1's ECDSA, with an RFC 6979 nonce and a low-S signature.
   When R is high, the app grinds the way Bitcoin Core's `CKey::Sign` does:
   - first without extra data;
   - then with a 32-byte little-endian counter of 1, 2, …;
   - until the compact R's first byte is below `0x80`.

   The code is in `app/src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Jni.kt`.
3. **Every signature is verified twice:**
   - inside the Bitcoin layer (`Crypto.sign`);
   - by the app, against the BIP-143 hash it works out again from the PSBT as it was reviewed, with
     the amount it declares (`PsbtSigner.signatureVerifies`).

   A signature over any other transaction, amount or sighash type fails. If any signature fails,
   none is released.
4. **A wipe during signing:** if the wallet was wiped while the signatures were being made, nothing
   is released and the signatures are zeroed.
5. **The signed PSBT** is shown as `ur:crypto-psbt` frames, with a density control.

## Refusals, as tested

Each case below was run on regtest against Bitcoin Core 32.1, with the app on an emulator reading QR
codes. The results are in the audit record: the regtest matrix report, and the harness report for
X8.

| Case | What it is | Result | The reason shown |
|---|---|---|---|
| X1 | A Taproot input | Refused | "This transaction spends an input that isn't native segwit (P2WPKH), or doesn't say what it spends. Permafrost can size and check only native segwit inputs, so it doesn't sign this transaction." |
| X2 | An `OP_RETURN` output | Refused | "Output #0: This output carries data (OP_RETURN) and pays no address. Any coins sent to it are lost. Permafrost pays only the five standard address types (P2PKH, P2SH, P2WPKH, P2WSH and P2TR), so it refused." |
| X3 | Two inputs, previous transactions removed | Refused | "Inputs #0 and #1: Previous transaction missing, so the fee cannot be verified. Re-export the PSBT with non-witness UTXOs included." |
| X4 | An input of another wallet | Refused, the whole PSBT | "Input #1: This coin isn't this wallet's: the input names no key of this wallet's seed. Permafrost signs a transaction only when every input is a coin of this wallet." |
| X6 | PSBT version 2 | Not read | "This is a version 2 PSBT. Permafrost reads version 0 only: export it as version 0 (in Bitcoin Core, psbt_version=0)." |
| X7 | `SIGHASH_NONE` | Refused | "Input #0: Sighash type 0x2 was requested. Permafrost only signs with SIGHASH_ALL, which commits to the whole transaction, so it refused." |
| X8 | Change to index 1,000,005 | Refused | "Output #1: This output pays this wallet's change address #1000005. Permafrost shows and checks only the first 2000 addresses of each branch (#0 to #1999), and your wallets may never look this far for these coins, so it refused." |
| X8b | Change to index 2,000 | Refused | The same sentence, with change address #2000 |
| X8c | Change to index 1,999 | Signed, byte-equal to Bitcoin Core, mined | — |
| T1 | A signed transaction with one signature byte flipped | Rejected by Bitcoin Core's `sendrawtransaction` | — |

The test kit's cases add three more refusals, each in four QR forms:
- kat-03 and kat-04 each have three inputs without previous transactions;
- kat-05 declares an input amount that its previous transaction contradicts.

[TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md) lists the signing cases.
