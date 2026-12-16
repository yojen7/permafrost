# Testing and audits

This page lists what was tested, how, and with what result.
- **Run folders** (`release-…`, `emu-…`, `regtest-…`) are named as they are in the audit record,
  which holds their reports, logs and outputs.
- **The audit record** is the plan, the unit reports, the reviews and the scripts, in the audit
  repository (`audit/fable-2026-12/PLAN.md`, and the harness in `build/`).

<!-- PENDING: where the audit record is published (owner's decision); link it here and in README.md. -->

## JVM unit tests

**1,158 tests across 184 suites, 0 failures, 0 errors, 0 skipped** at commit `9ded1fbd` (run
`a private test run`, Gradle exit `0`; host JNI library `host-libsecp256k1-jni.so` SHA-256
`742a42e7323380e620ded30f33fca98a4bea876cc2c73c3b25b2330ae693b82c`). In the release check,
`testReleaseUnitTest` adds the 2 release-only tests in `ReleaseDeviceKeyTest`, giving **1,160 tests
across 185 suites, 0 failures, 0 errors, 0 skipped** (`a private run folder`, Gradle exit `0`).
They run in a pinned container, with the native code built from `app/src/secp256k1` for the build
machine, so the tests exercise the same libsecp256k1 and JNI glue as the app.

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

**Result on the emulator (rc1).** Run `rc1/emu-kat` at commit `9ded1fbd`, using debug APK
`a private run folder/out/Permafrost-0.1.0-debug.apk` (7,183,456 bytes, SHA-256
`7cf62a76edde44218f1c793abf3939cc0594d99e2e73c2895e04b9eb25746993`). Wallets `K1` (`73c5da0a`),
`K2` (`e5ddd654`) and `K3` (`a379dfa9`) imported and matched (`rc1/emu-kat/out/kat-results.jsonl`).
The app read each case from QR codes in four forms (animated UR, single UR, low-density UR, base64);
28 of 28 case runs exited `0` (`rc1/emu-kat/case-exits.tsv`):
- all 16 signed PSBTs (`kat-01`, `kat-02`, `kat-06`, `kat-07`, four forms each) passed and are
  byte-identical (whole decoded PSBT and returned UR text) to both the kit
  (`byte_identical_to_kit=true`) and the earlier `kimi-rename-review/emu-tip-r2` run (concatenated
  sorted `*.psbt.b64.txt` SHA-256 `ee8044743f52cfe53bbb43b935b2ac5ae03b2e3586e2ba7bec49889b01bb5d5e`);
- all 12 refusal forms (`kat-03`, `kat-04`, `kat-05`, four forms each) were refused with `Sign`
  disabled (`sign_enabled=false`);
- the overlay check (`views8_check.py overlay`, `rc1/emu-kat/out/views8-results.jsonl`) exited `0`
  with refusal retained (`signed=false`, `still_at_review=true`).

| Case | Wallet | Forms | Result | Signed PSBT bytes / QR parts | Raw PSBT SHA-256 |
|---|---|---|---|---:|---|
| `kat-06` | K1 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `PASS` | 606 / 2 | `e3fb21ba7acd709a934b24d93d711235c8b3b25d875361f20e1db395d088cb5c` |
| `kat-07` | K2 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `PASS` | 490 / 2 | `381c5cce95157f3ac449c230aaf9add8a6c006a38b6dd300ee61bcaacc154a33` |
| `kat-01` | K3 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `PASS` | 514 / 2 | `b1d98d4ddf1f967c2548487b28406998d0feb28746b297fbc479acee28695121` |
| `kat-02` | K3 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `PASS` | 972 / 3 | `58dadd9cbf08bea3c83d233d9e4b6d0c67a6dae4fe477f810656d681f0087e72` |
| `kat-03` | K3 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `REFUSED` | — | — |
| `kat-04` | K3 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `REFUSED` | — | — |
| `kat-05` | K3 | `ur`, `ur-single`, `ur-low`, `base64` | 4/4 `REFUSED` | — | — |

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

**Regtest matrix on rc1 (`rc1/regtest`).** Run at commit `9ded1fbd` with debug APK
`a private run folder/out/Permafrost-0.1.0-debug.apk` (7,183,456 bytes, SHA-256
`c0f584cc81d0c74341089e1f61e377611d1d833c05dcc9151ce4309507ec4e82`) against Bitcoin Core 32.1
(tarball SHA-256 `61545c17c3120fb7412f896d248b11993af04ec8817aad3649c55b2afb044963`, `VERIFY PASS`
and `KEYSERVER PASS`; `bitcoind` SHA-256 `580ac61190154da31aac3f82d13c4254ef453d70e1bf2c39d338dac5129c92ac`).
Prepare finished at height 141 with address gap 2,000 (`RESULT PASS (0 failed checks)`); finish
mined block `252f164c9b90551d4838a0df18e624670ab976691adb737f3a6378d5d3d6603e` at height 142
(`rc1/regtest/regtest-finish-matrix/out/SUMMARY.txt`, `results.json`, `a private run record`).

On `X6` (PSBT version 2), the refusal banner shows in its screenshot
(`rc1/regtest/regtest-sign-matrix/out/refuse-X6-open-3.png`: `"This is a version 2 PSBT. Permafrost
reads version 0 only: export it as version 0 (in Bitcoin Core, psbt_version=0)."`) and nothing was
signed, but the harness recorded `NOT READ` from an empty screen dump, so the finish reads
`RESULT FAIL (1 failed checks)` (`X6 refusal was observed no captured screen`) for that capture
alone.

| Case | What it is | Expect | Observed | `byte_psbt` / `byte_tx` | Conf | Fee (BTC) / Core fee | vsize | txid or refusal |
|---|---|---|---|---|---:|---|---:|---|
| R3 | 5 inputs, receive and change paths | sign | `SIGNED` | true / true | 1 | `3.536e-05` / same | 412 | `4b130c59cc091cad542d0255d63093e922b56fcfcc2c002c152f1b395d5779a1` |
| R4 | 20 inputs (20/20 QR parts) | sign | `SIGNED` | true / true | 1 | `0.00011816` / same | 1,428 | `3c84ed421bd33bb9404a57f470e3c15336d286df222d9a5cbf1e9466b62bf7a0` |
| R5 | 12 outputs: 11 payments + change (3/3 QR parts) | sign | `SIGNED` | true / true | 1 | `4.768e-05` / same | 451 | `b68ae45c48b09769fc636fed177cd10499916106eca4f058b65d40c21c183825` |
| R6 | Transaction version 1, final sequences | sign | `SIGNED` | true / true | 1 | `1.328e-05` / same | 141 | `90952939b14ff12d1cbf10e2f47e8f62cda44ae4348dd24759315e132627401b` |
| R7 | `walletcreatefundedpsbt`, locktime JSON `null` (produced 0) | sign | `SIGNED` | true / true | 1 | `2.82e-06` / same | 141 | `cce3ef9f1cba9933c6fa8b7cc3034c1648f36de99002f2b4ad91e3e24e3eaf69` |
| R8 | `walletcreatefundedpsbt` v0, Core's change | sign | `SIGNED` | true / true | 1 | `2.82e-06` / same | 141 | `d3d46556212d0c1cbaf6a9a714ae791aa458db85b968c50feb86450360444291` |
| X1 | Taproot input | refuse | `REFUSED` | — | — | `2e-05` | — | Input is not native SegWit (P2WPKH) or does not say what it spends |
| X2 | `OP_RETURN` output | refuse (plan suspect) | `REFUSED` | — | — | `1.672e-05` | — | Output #0 is `OP_RETURN` and pays no address |
| X3 | 2 inputs without previous transactions | refuse | `REFUSED` | — | — | `1.88e-05` | — | Inputs #0 and #1 missing previous transactions |
| X4 | Foreign key on input #1 | refuse | `REFUSED` | — | — | `1.88e-05` | — | Whole PSBT refused (Core sigs `[1, 0]`) |
| X5 | Input at receive index 1,000,005 | refuse (plan suspect) | `SIGNED` | true / true | 1 | `1.328e-05` / none (`mempool` base `1.328e-05`) | — (`mempool` 141) | `55c8c3f5c8789913dc0522d07a0a9ba8762abaebefd515cc1af571080e0de4a1` |
| X6 | PSBT version 2 | refuse | `NOT READ` | — | — | `1.328e-05` | — | Empty dump (`NOT READ`); screenshot `refuse-X6-open-3.png` shows version-2 refusal, nothing signed |
| X7 | `SIGHASH_NONE` (`0x2`) | refuse | `REFUSED` | — | — | `1.328e-05` | — | Sighash type `0x2` requested; only `SIGHASH_ALL` signed |
| X8 | Change at index 1,000,005 | refuse | `REFUSED` | — | — | `1.328e-05` | — | Change #1000005 past the #0 to #1999 bound |
| X8b | Change at index 2,000 | refuse | `REFUSED` | — | — | `1.328e-05` | — | Change #2000 past the #0 to #1999 bound |
| X8c | Change at index 1,999 | sign | `SIGNED` | true / true | 1 | `1.328e-05` / same | 141 | `6c0e38848e04ecce92ff51101df54a3d5af298bceb6bc49da5d97df74d105361` |

- **Refusal texts** for X1 to X8b are listed in [SIGNING-CHECKS.md](SIGNING-CHECKS.md).
- **Locktime and txids:** every signed case has locktime `0` and the same txid as the earlier
  `5d64b4dd` matrix (`R3`–`R8`, `X5`) and `28a358da` run (`X8c`). `R4` and `R5` both completed as
  `SIGNED` in-process on rc1 (where `5d64b4dd` had recorded `DECODE FAIL`).
- **T1:** a signature byte flipped on R4 input 0 was rejected by Bitcoin Core's `testmempoolaccept`
  and `sendrawtransaction` (`mempool-script-verify-flag-failed (Signature must be zero for failed
  CHECK(MULTI)SIG operation)`).
- **Fees:** for every signed case where Bitcoin Core reported `core_fee_btc` (`R3`–`R8`, `X8c`), the
  fee matches Core; for `X5`, `core_fee_btc` and `core_vsize` were `null` in the finish and
  `testmempoolaccept` reported base fee `1.328e-05` BTC and vsize 141, matching the review screen
  (`1,328 sats`, `141 vBytes`).
- **Core check v2:** `kimi-rename-review/regtest-finish-rename-review-r3` at commit `640f7f37`
  remained byte-identical on its four cases (one input; three inputs; `K2` with passphrase; no RBF).

## The release check

`build/permafrost/pf-release-check.sh` builds the release and debug APKs in a pinned container from
an exact commit, then checks them: **134 of 134** at `9ded1fbd` (`a private run folder`,
byte-identical to `a private run folder`).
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

The 11 screenshots in `docs/images/rc1/` (shown in [README.md](../README.md#screenshots)) were
captured in `rc1/emu-docs-shots` and documented in `rc1/screenshots/METHOD.md`.

- **Source commit and APK:** commit `9ded1fbd` (`9ded1fbd9c5bf1def808c957f47880585fdb0497`, clean
  tree), debug APK `a private run folder/out/Permafrost-0.1.0-debug.apk` (`7,183,456` bytes, SHA-256
  `7cf62a76edde44218f1c793abf3939cc0594d99e2e73c2895e04b9eb25746993`, application ID
  `io.github.yojen7.permafrost.debug`, `versionName` `0.1.0`, `versionCode` `1`).
- **Capture method and why in-guest capture is black:** Permafrost sets
  `WindowManager.LayoutParams.FLAG_SECURE` and `HIDE_NON_SYSTEM_OVERLAY_WINDOWS` on its activity
  window at startup (`app/MainActivity.kt`, `core/util/SecurityUtils.kt`), and `SecureDialog` sets
  `FLAG_SECURE` on dialogs. Because `FLAG_SECURE` blocks guest-side screenshot capture,
  `adb exec-out screencap -p` inside the guest returns an all-black app body (verified in the same
  session on paired controls for `01-first-run-welcome` and `05-wallet-details`: min/max/mean
  `0 / 0 / 0.0` in-guest vs. `0 / 237 / 18.58` and `0 / 237 / 20.47` from the emulator console,
  `rc1/emu-docs-shots/out/docs-flag-secure/`; `dumpsys window windows` confirmed `all_secure=true`
  and `all_hide_overlays=true` on all 11 shots, `rc1/emu-docs-shots/out/docs-window-flags.jsonl`).
  Every screenshot was therefore captured outside the guest via the emulator console framebuffer
  command `adb emu screenrecord screenshot <dir>` (`kat_emulator.py:314-332`), in an offline
  emulator container (`a local container image`, `--network=none`, `1080x2424`, density `420`,
  dark mode, font scale `1.0`, demo status bar `12:00`).
- **Debug banner on `01` and `04`:** the red bar
  `DEBUG BUILD: key is not in StrongBox (PERMAFROST-NO-STRONGBOX-TEST-KEY)` appears at the top of
  `01-first-run-welcome.png` and `04-unlock.png` only. Both screens use `authPage()`, which draws
  `DeviceKeyFactory.banner(...)`; on debug builds without StrongBox that returns the non-StrongBox
  warning, while on release builds `banner()` returns `null` (verified by `ReleaseDeviceKeyTest`
  and release check section 2). The remaining nine screenshots are in-session screens without
  `authPage()` and show no banner.
- **Public test seeds and throwaway inputs:** only public KAT vectors
  (`audit/kat/vectors/expected.json`) and throwaway emulator-only credentials (app password
  `test-main-pass-1`, screen-lock PIN `135790`) were used:
  - `K1` (`abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon
    about`, no passphrase, fingerprint `73c5da0a`), entered on import step 2 only for
    `03-published-seed-warning.png` and not imported;
  - `K3` (`eyebrow future member melody vast firm slot milk frame grain visit proud`, passphrase
    `kat dice public 7`, testnet, fingerprint `a379dfa9`) for `02-seed-keyboard.png`,
    `05-wallet-details.png`, `06-account-export-qr.png`, `07-psbt-review.png` (`kat-02`),
    `08-refusal.png` (`kat-05`), `09-signed-psbt-qr.png` (`kat-02`), and `10-check-paper-backup.png`.
- **Files in `docs/images/rc1/`:** ten PNGs (`01`–`07`, `09`–`11`, each 120–240 KB) are copied
  verbatim from `rc1/screenshots/`. One PNG exceeded 300 KB (`08-refusal.png`, 345,220 bytes) and
  was losslessly re-encoded from opaque RGBA to RGB PNG with Pillow 13.0.0
  (`optimize=True, compress_level=9`, verified identical in decoded RGB bytes across the `1080x2424`
  image) to 281,272 bytes (SHA-256 `56ccb415880ab5365c1e8f69105390babfe96abae6a2efbe9f5055563f8fe125`).
