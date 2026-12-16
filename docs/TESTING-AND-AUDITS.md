# Testing and audits

This page lists what was tested, how, and with what result.
- **Run folders** (`release-…`, `emu-…`, `regtest-…`) are named as they are in the audit record,
  which holds their reports, logs and outputs.
- **The audit record** is the plan, the unit reports, the reviews and the scripts, in the audit
  repository (`audit/fable-2026-12/PLAN.md`, and the harness in `build/`).

<!-- PENDING: where the audit record is published (owner's decision); link it here and in README.md. -->

## JVM unit tests

**1,142 tests, 0 failures** at commit `4dc0e8b8` (run `a private run folder`). They run in a
pinned container, with the native code built from `app/src/secp256k1` for the build machine, so the
tests exercise the same libsecp256k1 and JNI glue as the app.

<!-- PENDING: the count at rc1. -->

Among them:
- **bitcoin-kmp's own tests, with Bitcoin Core's vectors:**
  - transactions (`tx_valid.json`, `tx_invalid.json`), scripts (`script_tests.json`) and signature
    hashes (`sighash.json`);
  - Base58 and key encoding;
  - BIP-341's wallet vectors and the Taproot functional tests. These run the sighash code that moved
    to the test sources.

  The tests that need a libsecp256k1 module Permafrost doesn't build are pinned, by
  `BitcoinKmpModulesNotBuiltTest`, to the exact outcome they must have.
- **BIP-39:** the 24 English vectors (`Bip39SeedTest`, `testdata/Bip39Vectors.kt`).
- **BIP-174's official signer vectors,** run through the app's own signing checks
  (`PsbtOfficialSignerVectorsTest`).
- **The known-answer kit** (below), signed on the JVM (`KatKnownAnswerTest`).
- **The secret-ownership inventory:** every place in the shipped source where a secret array is
  copied must be listed, and every listed place must exist (`MasterKeyTest`).
- **The native surface:** exactly the 13 native functions the app reaches are present, and every
  other wrapper method throws (`NativeReachabilityTest`).
- **Provenance:**
  - every absorbed bitcoin-kmp file is in the map, and every unchanged one is the tag's blob
    (`BitcoinKmpTreeTest`);
  - libsecp256k1's tree is the pinned commit's, unmodified (`Libsecp256k1TreeTest`).
- **The release build:** a release-build test of the StrongBox device key (`ReleaseDeviceKeyTest`).

## Broken variants

Each change since the secrets work came with deliberately broken copies of the code, and the tests
had to catch them. `build/permafrost/pf-mutants.sh` applies each patch in the container and runs the
focused tests.

| Change | Variants | Caught | Run |
|---|---:|---:|---|
| Secrets in memory (M4) | 17 | 17 (one after a follow-up commit) | `a private run folder`, `a private run folder` |
| Low-R grinding | 4 | 4 | `a private run folder` |
| Secrets and runtime follow-ups | 21 | 21 | `a private run folder` |
| Their fix round | 10 | 10 | `a private run folder` |
| Wipeable keys and strict parsing (absorb step 2) | 34 | 34 | `a private run folder` |
| The paper-backup check | 10 | 10 | `a private run folder` |
| The regenerated kit (one signature byte flipped) | 1 | 1 | `a private run folder` |

## The known-answer kit

**The kit** is in the audit record, `audit/kat/`. Every seed in it is public test data: never send
coins to its addresses.
- **K1:** the BIP-84 test vector.
- **K2:** a Trezor python-mnemonic vector, with the passphrase `TREZOR`.
- **K3:** a seed made from a published dice string.

**The cases:**

| Case | Wallet | What it is | Expected |
|---|---|---|---|
| kat-01 | K3 | 1 input with its previous transaction, 1 payment | signed |
| kat-02 | K3 | 2 inputs with previous transactions, payment and change, RBF | signed |
| kat-03 | K3 | 3 inputs without previous transactions | refused |
| kat-04 | K3 | A fee bump of kat-03, declared the same way | refused |
| kat-05 | K3 | kat-03's first input declared with a different amount | refused |
| kat-06 | K1 | 1 input with its previous transaction, payment and change, RBF | signed |
| kat-07 | K2 | 1 input without its previous transaction, payment and change, RBF | signed |

**How the expected values were made.** They were computed by three independent implementations,
each through its own nonce call:
- embit, in pure Python;
- coincurve, over libsecp256k1;
- python-ecdsa.

Low-R grinding was done the way Bitcoin Core's `CKey::Sign` does it. All three agree on every
signature, and the generator runs 211 cross-checks (`audit/kat/vectors/PROVENANCE.json`).

**Result on the emulator.** The app read each case from QR codes, in four forms (animated UR, single
UR, low-density UR, base64):
- all 16 signed PSBTs are byte-identical to the kit's, whole, not only their signatures;
- all 12 refusals were refused.

That was run `kimi-rename-review/emu-tip-r2`, on commit `640f7f37`, whose code equals `4dc0e8b8`'s
but for comments in the C glue.

<!-- PENDING: the kit run on rc1. -->

## Bitcoin Core

**The release.** Bitcoin Core 32.1's release was verified before use, offline:
- the tarball's SHA-256 (`61545c17…`) is the one in `SHA256SUMS`;
- `SHA256SUMS.asc` carries 8 good builder signatures;
- 14 `guix.sigs` attestations list the same hash.

The checks ran in containers with no network.

**Bitcoin Core signs the kit** (Core check v2, `core-check-v2/core-kit`):
- 13 inputs are byte for byte the kit's;
- kat-05's one difference is by design: Bitcoin Core signs the amount the PSBT declares, and
  Permafrost refuses the case;
- 4 of 4 negative controls were rejected: `s + 1`, the amount + 1 sat, the locktime + 1, and the
  previous output + 1 sat.

**Regtest, end to end.** On a fresh regtest chain, Bitcoin Core made version 0 PSBTs, the app signed
them on an emulator over QR codes, and Bitcoin Core finalized, checked and mined them.

| Set | Cases | Result |
|---|---|---|
| Core check v2 | One input; three inputs; K2 with its passphrase; no RBF | The whole signed PSBT and the final transaction byte-identical to Bitcoin Core's `walletprocesspsbt`, all four mined (latest: `kimi-rename-review/regtest-finish-rename-review-r3`, commit `640f7f37`) |
| Matrix R3 | 5 inputs, from the receive and change branches | Byte-equal to Bitcoin Core, mined |
| Matrix R4 | 20 inputs | Byte-equal, mined |
| Matrix R5 | 11 payments plus change | Byte-equal, mined |
| Matrix R6 | Transaction version 1, final sequences | Byte-equal, mined |
| Matrix R7 | `walletcreatefundedpsbt` | Byte-equal, mined |
| Matrix R8 | Bitcoin Core chose the change | Byte-equal, mined |
| Matrix X5 | An input at receive index 1,000,005 | Signed, byte-equal, mined |
| X8c | Change at index 1,999 | Signed, byte-equal, mined |

- **The matrix's refusals,** X1 to X8, are listed in [SIGNING-CHECKS.md](SIGNING-CHECKS.md).
- **T1:** a signature byte flipped in a final transaction was rejected by Bitcoin Core's
  `sendrawtransaction`.
- **Fees:** in every signed matrix case, the fee the review shows equals Bitcoin Core's.
- **When they ran:** the matrix ran on commit `5d64b4dd`, and X8 on `28a358da`. Since then, absorb
  step 2 changed the key types, the PSBT parsing and the size estimate. The kit and the Core check
  v2 set were run again afterwards, on `640f7f37`, and stayed byte-identical.

<!-- PENDING: the matrix on rc1. -->

## The release check

`build/permafrost/pf-release-check.sh` builds the release and debug APKs in a pinned container from
an exact commit, then checks them: **134 of 134** at `4dc0e8b8` (`a private run folder`).
Its 16 sections check, among others:
- the release dex has no emulator key, fake key or debug banner;
- every library MetroVault had is absent from the classpath and from the dex, each with a positive
  control;
- the release runtime classpath is `kotlin-stdlib` alone;
- the APK's only native library is `libsecp256k1-jni.so`, the pinned build for its ABI;
- the release APK's permissions are exactly the three;
- the manifest requires StrongBox;
- `gradle/verification-metadata.xml` is strict and complete, and the builds pass under it;
- the absorbed trees' provenance.

## Emulator trials, and the memory scan

- **U10-1 and P10-1** check what is on screen after leaving the app, and where coming back lands
  ([SECURITY-MODEL.md](SECURITY-MODEL.md), "Sessions").
- **The memory scan** searches the locked app's whole process for its secrets
  ([SECURITY-MODEL.md](SECURITY-MODEL.md), "The memory scan").

## Testnet and mainnet

<!-- PENDING: the device round on a phone: setup, StrongBox, the kit, testnet transactions (txids may be listed), then a small mainnet send (done and what was checked; no txids). -->

## Audits

The audits were done by AI agents, not by human auditors. The design-phase audits and step reviews
before the release candidate were fact-finding: they were done by several AI models, and every fix
from them is already in this tree. The version name is 0.1.0 until the 1.0 candidate is tagged.

**The release candidate's independent audits:**

<!-- PENDING: one table per release-candidate audit, each run separately on rc1: the model, the date, the scope, the findings by severity, and what was fixed or adopted, with commits. Cite results only after each audit has run. -->

## Screenshots

<!-- PENDING: the method. Every build sets FLAG_SECURE, and debug builds show a "DEBUG BUILD" banner. The screenshots are to be taken on an emulator with a public test seed; record here how they were taken and from which commit. -->
