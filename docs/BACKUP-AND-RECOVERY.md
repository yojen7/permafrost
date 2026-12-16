# Backup and recovery

Your paper backup (the seed words, and the passphrase if you use one) is the only copy of the wallet
that outlives the phone. Permafrost doesn't show the seed after import and doesn't export it.

**Why the app shows no seed.** Permafrost never makes the seed: you made it, and wrote it down
before importing it. A second readable copy on the phone would add nothing to that paper, and it
would add a screen that shows the secret. MetroVault's seed screen was removed for that reason
([SECURITY-MODEL.md](SECURITY-MODEL.md), "What was removed").

## Checking your paper backup

With the wallet open, choose **Check paper backup** on the wallet's screen:
1. Pick the number of words, and type them on the app's own seed keyboard. No system keyboard is
   used.
2. Tap **Check**. The app answers with one sentence:
   - "This matches the wallet's seed.";
   - or "This doesn't match the wallet's seed. Check each word and its order."
3. The typed words are cleared as the answer appears. To check again, type them again.

What the check does and doesn't do:
- **It never shows the seed,** and never says which word is wrong or how many are wrong.
- **It compares** the entropy of the typed words with the open wallet's stored entropy, over a fixed
  32-byte scan that doesn't stop at the first difference
  (`domain/service/bitcoin/PaperBackup.kt`, `domain/Wallet.kt`, `matchesPaperBackup`).
- **It wipes** the typed words, their entropy and the stored copy before the answer shows: after a
  match, a mismatch, an error, Back, a lock or leaving the app
  (`feature/wallet/details/PaperBackupScreen.kt`).
- **It gives no answer** when no wallet session is open, rather than saying "doesn't match".
- **It doesn't check the passphrase,** which isn't stored. Opening the wallet already refuses a
  passphrase whose fingerprint doesn't match ([PASSPHRASE.md](PASSPHRASE.md)).
- **Words with a bad checksum** get the import's message, "These words don't form a valid seed.
  Check each word.", and can't be checked.

How it was tested: match and mismatch tests over the 24 BIP-39 test vectors and the kit's wallets,
same-length and wrong-length mismatches, a fixed scan length, wiping on every path, and ten broken
variants of the code, each caught (`PaperBackupTest`, `a private run folder`). It was
run on an emulator at two font sizes ([TESTING-AND-AUDITS.md](TESTING-AND-AUDITS.md)).

**Don't check a backup by deleting the wallet and importing it again.** If the paper is wrong,
the deletion destroys the only correct copy of the seed.

If you use a passphrase, it is part of the backup. A wrong passphrase gives a different fingerprint,
and the app refuses it ([PASSPHRASE.md](PASSPHRASE.md)).

## If the paper backup is lost

You can't know who has a lost backup: it may be destroyed, or it may be in someone's drawer. So
treat the old seed as exposed, and move the coins to a new seed while this phone can still sign for
the old one:
1. Make a new seed with dice ([SEED-FROM-DICE.md](SEED-FROM-DICE.md)), and write the new backup down.
2. Set the new seed up as a new wallet on a second offline signer, for example a second phone with
   Permafrost.
   - Keep the old wallet on this phone until the sweep is done. A vault holds one wallet, and with
     the paper gone, the vault is the only copy of the old seed.
3. Pair the new wallet with Sparrow, and take one of its receive addresses. Check the address on the
   new signer's screen.
4. In Sparrow, on the old wallet, send everything to that address. Sign the transaction with the old
   wallet on this phone, then broadcast it.
5. Check in Sparrow that the coins arrived in the new wallet.
6. Wipe the old wallet on this phone: **Settings**, **Danger zone**, **Delete wallet**. If you
   like, this phone can then hold the new wallet: import the new seed.

Writing the old seed down again is not a recovery: whoever has the lost copy could still spend from
it.

## If the phone, or its key, is lost

- **The stored wallet can't be opened any more** when the screen lock was removed, or reset without
  the old one, after a system downgrade, or after a factory reset. The system destroys the
  StrongBox key, and the app says so ([STRONGBOX.md](STRONGBOX.md)).
- **A lost or broken phone** leaves the coins where they are, on the chain.
- **In either case,** restore from your paper backup:
  - on a new phone with Permafrost;
  - or in any wallet that supports English BIP-39 words, BIP-84 and, if you use one, the same
    passphrase.
- **If someone else may have the phone,** they still need your app password, and your screen lock
  for every password guess. The tenth wrong password wipes the vault. If you think both may be
  known, move the coins to a new seed, as above.
