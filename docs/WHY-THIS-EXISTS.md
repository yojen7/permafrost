# Why this exists

## The starting point

Permafrost started from a recommendation that is often given: instead of a dedicated hardware wallet,
use a spare device as an offline signer. Some people suggest an old phone from another vendor, and
others an old laptop running Bitcoin Core with its network cable unplugged. The laptop setup has
clear properties:
- the code that signs is Bitcoin Core's;
- anyone can read it and build it;
- its signatures follow Bitcoin Core's own rules.

But a laptop is large, and it carries a whole desktop operating system.

Permafrost aims for the same properties on a small phone:
- the signing is done by Bitcoin Core's library, libsecp256k1, and checked byte for byte against
  Bitcoin Core;
- on top of it is only what working with Sparrow needs, which is reading and showing QR codes;
- the phone's StrongBox secure element is added, so the stored seed is bound to that phone and its
  screen lock.

The project was also shaped by reports of problems with signers and their vendors:
- weak randomness when keys were made;
- signing flaws;
- customer databases taken;
- a compromised software package.

The section below lists the ones that have primary sources. They are facts about those products at
those times, and nothing more. They say nothing about any other product, and none of them is used
here to rank one option above another. What they did do is set the design goals:
- read every line that touches the keys;
- build it from source;
- take no randomness from the phone for seeds or signatures;
- check the signatures against Bitcoin Core.

The rest of these docs are the evidence for how far Permafrost meets those goals, so that you can
judge for yourself.

## Comparing the options, property by property

The table ranks nothing, and every option has its strengths. Read the rows that matter to you.
- The columns for a dedicated hardware wallet and for an old phone from another vendor describe
  each category in general. Specific products differ, so check yours.
- The Permafrost column states what this repository does, with where to check it.

| Property | A dedicated hardware wallet | An old phone from another vendor, offline | An offline laptop running Bitcoin Core | Permafrost on a dedicated phone |
|---|---|---|---|---|
| Source open | Varies by vendor: all of the firmware, part of it, or none | The signer app may be open; the phone's OS and firmware usually are not | Bitcoin Core is open source; the laptop's OS may be | The app, its Bitcoin layer, the JNI wrapper and libsecp256k1 are all in this repository ([CODE-AND-DEPENDENCIES.md](CODE-AND-DEPENDENCIES.md)); the phone's OS is your choice |
| Build it yourself | Some vendors publish reproducible firmware builds; installing your own build is often not possible | You can build an open signer app, but usually not the OS | Yes, and Bitcoin Core's builds are reproducible | Yes: you build it, sign it with your own key and install it ([BUILD-SIGN-INSTALL.md](BUILD-SIGN-INSTALL.md)) <!-- PENDING: reproducibility by two independent builders, from the rc1 build round --> |
| Secure element and its use | Often has one, and in many designs it holds the seed and signs. A strength: a small, purpose-built chip | Depends on the phone | Usually none is used for Bitcoin keys | StrongBox holds one HMAC key that the vault key is derived through. It never holds the seed, and signing happens in the app ([STRONGBOX.md](STRONGBOX.md)) |
| OS and attack surface | Small, single-purpose firmware, which is a strength | A full phone OS | A full desktop OS | A full phone OS of your choosing, running one app with three permissions and no network permission ([SECURITY-MODEL.md](SECURITY-MODEL.md)) |
| Update model | Firmware updates from the vendor, usually through a computer | OS and app updates from the vendor, which need a network | You install new Bitcoin Core versions yourself | You build and install each version yourself, and choose how the OS is updated ([KNOWN-RISKS.md](KNOWN-RISKS.md)) |
| Randomness for the seed | Usually the device's own generator; some also accept dice | The app's generator, or dice if offered | Bitcoin Core's generator, or a seed made elsewhere | None: Permafrost doesn't generate seeds. You make the seed with dice, and the app checks it ([SEED-FROM-DICE.md](SEED-FROM-DICE.md)) |
| Randomness in signing | Varies by product and signature type | Varies | None: RFC 6979 nonces, with low-R grinding | None: RFC 6979 nonces through libsecp256k1, with Bitcoin Core's low-R grinding ([SIGNING-CHECKS.md](SIGNING-CHECKS.md)) |
| Offline, and how | Many models have no network hardware; they connect by USB, Bluetooth or QR | Radios turned off by the user, though the hardware still has them | Network turned off by the user, or no network hardware | No network permission and no trusted certificates; QR codes only; you turn the radios off ([SECURITY-MODEL.md](SECURITY-MODEL.md)) |
| Supply chain | You trust the vendor's hardware, firmware and shipping | You trust the phone's vendor and the signer app's publisher | You trust the laptop, its OS and your Bitcoin Core download | You trust the phone and its OS, the build toolchain and kotlin-stdlib, all pinned by checksum; the rest is source you build ([CODE-AND-DEPENDENCIES.md](CODE-AND-DEPENDENCIES.md)) |
| Vendor and your data | A purchase usually leaves a name and an address with the vendor and its shop | The phone vendor's account, if one was used | None needed | None needed: no account and no server |

## Sourced incidents

Each row gives what its source says, about that product at that time only.

### Randomness when keys were made

| Product or library | When | What happened | Source |
|---|---|---|---|
| Android's Java `SecureRandom`, as Bitcoin wallet apps on Android used it | August 2013 | The platform's random generator wasn't always seeded properly, so apps that used it for signing or key generation could get weak values. Wallet apps were updated, and their users were told to move their coins to new keys | bitcoin.org's alert of 11 August 2013: https://bitcoin.org/en/alert/2013-08-11-android; Google's Android Developers Blog, "Some SecureRandom Thoughts", 14 August 2013: https://android-developers.googleblog.com/2013/08/some-securerandom-thoughts.html |
| Trust Wallet browser extension | Wallets made 14 to 23 November 2022; post-mortem April 2023 | New wallets were made from a generator with too little entropy, so their keys could be searched for (CVE-2023-31290) | https://community.trustwallet.com/t/browser-extension-wasm-vulnerability-postmortem/750787 |
| Libbitcoin Explorer (`bx`) 3.0.0 to 3.6.0, the `bx seed` command | Thefts from July 2023; disclosed August 2023 | Seeds came from a Mersenne Twister generator seeded with 32 bits of the system time, so they could be searched for (CVE-2023-39910) | https://milksad.info/disclosure.html; https://nvd.nist.gov/vuln/detail/CVE-2023-39910 |
| BitcoinJS, with the JSBN library, in wallets made in the early 2010s ("Randstorm") | Disclosed in 2023 | Weak browser randomness in key generation | Unciphered's disclosure: https://www.unciphered.com/responsible-rescue/ |

**A note on the 2013 incident:** it was in the Android platform, which Permafrost runs on. Permafrost
takes no randomness from the platform for anything that touches a Bitcoin key:
- it makes no seed;
- its signing nonces come from the key and the message alone (RFC 6979), as in Bitcoin Core;
- the one random value it uses near libsecp256k1 is a seed for the library's side-channel blinding
  (`secp256k1_context_randomize`), which libsecp256k1 doesn't need for correct signatures.

The platform's generator is also used for the vault's random values (`core/storage/Vault.kt:56`) and for the duress stand-in wallet (`domain/manager/WalletCreationManager.kt:87`), whose seed is thrown away.

### Signing

| Product or library | When | What happened | Source |
|---|---|---|---|
| Ledger's Bitcoin app, Taproot (Schnorr) signing | Fix merged 19 October 2026 | The pull request moves Taproot signing to BIP-340's default nonce, derived from the key, the message and auxiliary randomness, and verifies each signature before it is returned | https://github.com/LedgerHQ/app-bitcoin/pull/574 |

### Vendor data

| Product or library | When | What happened | Source |
|---|---|---|---|
| Ledger's e-commerce and marketing database | Accessed in June 2020; data published in December 2020 | Customer contact and order data were exposed. Ledger said the breach concerned e-commerce data only | https://www.ledger.com/addressing-the-july-2020-e-commerce-and-marketing-data-breach; https://www.ledger.com/message-ledgers-ceo-data-leak |
| Trezor's newsletter provider | September 2026 | An attacker used the provider's systems to send phishing emails from customer accounts, Trezor's among them. Trezor said no Trezor product, wallet or account system was affected | https://trezor.io/blog/news/security-incident-at-brevo-our-third-party-email-provider |

### Software supply chain

| Product or library | When | What happened | Source |
|---|---|---|---|
| Ledger Connect Kit (npm), versions 1.1.5 to 1.1.7 | 14 December 2023 | Malicious versions were published to npm and drained funds through applications that loaded the library | https://www.ledger.com/blog/security-incident-report |

Incidents with no primary source were left out.

## What Permafrost does about each kind of problem

These are facts about Permafrost's code, each with where to check it. They are not claims about
other products.

- **Seed randomness:** the app has no seed generator. You make the seed with dice, and the app
  checks its checksum ([SEED-FROM-DICE.md](SEED-FROM-DICE.md)). The one mnemonic it makes is the
  throwaway wallet that opens after a duress password wipes the vault ([SECURITY-MODEL.md](SECURITY-MODEL.md)).
- **Signing randomness:** there is no Schnorr or Taproot signing, and the app signs only its own
  native SegWit inputs, with ECDSA. Each nonce is RFC 6979, derived from the key and the message
  hash; when its R value is high, the app grinds exactly as Bitcoin Core's `CKey::Sign` does
  (`app/src/secp256k1/java/io/github/yojen7/permafrost/secp256k1/Secp256k1Jni.kt`).
- **Tested against independent software and Bitcoin Core:**
  - the test kit's expected signatures were computed by three independent implementations, embit,
    coincurve and python-ecdsa, which agree with each other;
  - the signed PSBTs the app returns on an emulator are byte-identical to them;
  - on regtest, the app's signed PSBTs and final transactions are byte-identical to Bitcoin Core
    32.1's own, and they were mined.

  A biased or random nonce would change the bytes and fail those comparisons
  ([TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md)).
- **Verify before release:** every signature is verified, against a hash worked out again from the
  reviewed transaction, before any signature leaves the phone ([SIGNING-CHECKS.md](SIGNING-CHECKS.md)).
- **Vendor data:** there is no vendor account, shop or server.
- **Supply chain:**
  - one downloaded library ships in the APK, the Kotlin standard library;
  - every downloaded build artifact is pinned by SHA-256 and PGP signature;
  - the Bitcoin code and libsecp256k1 are source in this repository ([CODE-AND-DEPENDENCIES.md](CODE-AND-DEPENDENCIES.md)).
