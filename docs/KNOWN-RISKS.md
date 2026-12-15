# Known risks, and your own security process

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/`.

Risk can't be removed, only reduced and moved. This page lists the known limits of Permafrost, then
the areas your own process should cover.

## Known limits of the app

- **Secrets in memory.** The app zeroes the arrays it owns ([SECURITY-MODEL.md](SECURITY-MODEL.md)).
  It can't reach:
  - copies the Java runtime makes, which live until garbage collection;
  - the copies Android's text fields and the keyboard keep of the app password and the passphrase;
  - a keyboard's own clipboard suggestions, which can't be told apart from typing.

  The memory scan of a locked app still finds a few copies of the master key and of the account
  chain code before a collection, and none after it.
- **Side channels.** libsecp256k1's signing context is randomized once, when it is created, as
  libsecp256k1 recommends against timing and power analysis. Whether a phone exposes signing to
  such analysis was not measured.
- **Warnings that don't block.** A high fee shows a red warning, but you can sign. Read the review.
- **The 2,000-address bound.** An output that pays this wallet at index 2,000 or more, on either
  branch, is refused ([SIGNING-CHECKS.md](SIGNING-CHECKS.md)).
- **Several inputs need the previous transactions.** Without them the transaction is refused
  ([COMPANION-SETUP.md](COMPANION-SETUP.md)).
- **One number format.** Amounts and dates use the US format, whatever the phone's region.
- **Decoy and duress passwords are set at first setup or never.** They help against a demand to open
  the app. They don't help against someone who knows they exist, or who has your seed backup.
- **The paper backup is the only copy that outlives the phone.** Losing the StrongBox key is
  permanent ([STRONGBOX.md](STRONGBOX.md)).
- **It is not the laptop setup.**
  - Sparrow, not Bitcoin Core, builds the transactions. Permafrost checks them.
  - The Bitcoin layer, which computes sighashes and parses PSBTs, is Kotlin from bitcoin-kmp, not
    Bitcoin Core's C++. It is tested against Bitcoin Core's vectors, and its output is compared
    byte for byte with Bitcoin Core's ([TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md)).
- **The build toolchain is downloaded, not built from source.** A compromised compiler sees
  everything. Pinning and reproducing reduce that risk, but don't remove it
  ([CODE-AND-DEPENDENCIES.md](CODE-AND-DEPENDENCIES.md)).
- **The audits were done by AI agents, not human auditors** ([TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md)).
- **The phone's OS is part of what you trust:**
  - the keystore and StrongBox driver;
  - the screen-lock prompt;
  - the camera;
  - the keyboard;
  - the Java crypto providers that PBKDF2, HMAC, AES-GCM and SHA-256 run on.

## Your own security process: a checklist

### The phone
- [ ] Android 15 or later, with StrongBox confirmed ([STRONGBOX.md](STRONGBOX.md)), and used for
  nothing else.
- [ ] A hardened Android-based OS of your choosing, installed and verified by its own
  instructions.
- [ ] A screen-lock PIN or password that is hard to guess.
- [ ] No accounts signed in, and no apps beyond what the OS needs.
- [ ] Wi-Fi, Bluetooth, NFC and mobile data off, and no SIM. Permafrost has no network permission,
  but other software on the phone might.
- [ ] A plan for OS updates. An offline phone gets none unless you bring it online, so decide when
  and how, and whether the phone holds a wallet while you do it.
- [ ] Know that removing the screen lock, or a factory reset, loses the stored wallet.

### The companion computer
- [ ] Sparrow downloaded from its own site, with its signature verified by Sparrow's instructions.
- [ ] Your own node, on a separate machine ([COMPANION-SETUP.md](COMPANION-SETUP.md)).
- [ ] Treat the computer's screen as possibly wrong: check every address and amount on the phone.
- [ ] Keep the xpub on your own machines ([QUANTUM.md](QUANTUM.md)).

### Seeds and backups
- [ ] The seed made with dice ([SEED-FROM-DICE.md](SEED-FROM-DICE.md)), on paper, and never typed
  anywhere else.
- [ ] A restore tested before you fund the wallet.
- [ ] Backups in more than one place, protected against fire and water. Metal plates are one option.
- [ ] The passphrase backed up, and where it is written down for your heirs ([PASSPHRASE.md](PASSPHRASE.md)).
- [ ] An inheritance note: what exists, where it is, and how to restore it, without the secrets
  themselves.

### People and places
- [ ] Sign where no camera and no person can see the phone's screen or your typing.
- [ ] Decide at first setup whether to set a decoy or a duress password: you can't add them later.
- [ ] Don't tell people what you hold, or where the backups are.

### Supply chain
- [ ] Build from source and sign with your own key ([BUILD-SIGN-INSTALL.md](BUILD-SIGN-INSTALL.md)).
- [ ] Check the About screen's source commit, certificate and APK hash after each install.
- [ ] Read the audit record and the release notes of each new version before you install it.

### Practice
- [ ] A full round on testnet first, then a small mainnet send ([COMPANION-SETUP.md](COMPANION-SETUP.md)).
- [ ] Check your paper backup from time to time ([BACKUP-AND-RECOVERY.md](BACKUP-AND-RECOVERY.md)).
