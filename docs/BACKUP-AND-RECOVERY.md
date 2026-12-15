# Backup and recovery

Your paper backup (the seed words, and the passphrase if you use one) is the only copy of the wallet
that outlives the phone. Permafrost doesn't show the seed after import and doesn't export it.

**Why the app shows no seed.** Permafrost never makes the seed: you made it, and wrote it down
before importing it. A second readable copy on the phone would add nothing to that paper, and it
would add a screen that shows the secret. MetroVault's seed screen was removed for that reason
([SECURITY-MODEL.md](SECURITY-MODEL.md), "What was removed").

## Checking your paper backup

<!-- PENDING: the "Check paper backup" flow is being built on branch backup-check. Describe it from the merged code: where the item is, what it shows, and how it was tested (match and mismatch tests, constant-time comparison, wiping). Until it is merged, only the method below works. -->

**The planned flow:**
1. With the wallet open, you type your words on the app's own seed keyboard.
2. The app compares them with the stored seed and answers only "This matches the wallet's seed." or
   "This doesn't match the wallet's seed."

The flow never shows the seed, and never says which word is wrong.

**The method that works today:**
1. Note the wallet's master fingerprint and its first receive address.
2. Delete the wallet (**Settings**, **Danger zone**, **Delete wallet**).
3. Import it again from your paper.
4. Check that the fingerprint and the first address are the same.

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
