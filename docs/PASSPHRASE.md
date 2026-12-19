# The BIP-39 passphrase

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/`.

A BIP-39 passphrase is an extra word or phrase that, together with your seed words, makes a
different wallet:
- the same 12 or 24 words with another passphrase give another master fingerprint and other
  addresses;
- without the passphrase, the words alone open a wallet with nothing in it.

## How Permafrost handles it

- **It is never saved.** As the import says: "Permafrost never saves the passphrase. You type it
  each time you open this wallet, and a passphrase that gives a different fingerprint is refused."
  The vault holds the seed's entropy alone (`domain/manager/PassphraseManager.kt`).
- **It is entered once a session.**
  - When you open a wallet that has one, the app asks for it, and keeps asking until a correct one
    is given.
  - Leaving the app locks it and ends the session, so you type the passphrase again next time.
- **It is checked by fingerprint.**
  - At import, the app records the master fingerprint of the seed with your passphrase.
  - Each later entry derives the seed again and compares the fingerprints.
  - A mismatch is refused, naming both fingerprints, so a typo does not open a different, empty
    wallet under your wallet's name.
  - The fingerprint is four bytes. A wrong passphrase has about one chance in four billion of
    giving the same one, so a match is strong evidence of the right passphrase, not proof. The
    addresses are the proof: compare the first receive address with your records.
- **It is typed twice at import** ("Type it again").
- **It is held in memory only while the wallet is open.**
  - The derived seed is kept, as bytes, for the session, and wiped when the session ends.
  - The passphrase itself is a character array, zeroed by the code that owns it once it has been used.
  - [SECURITY-MODEL.md](SECURITY-MODEL.md) gives the limits: the system keyboard and Android's text
    fields keep their own copies of what you type.

## The character rules, and why

- **Printable ASCII only:** space to `~`. That is letters A to Z and a to z, digits, punctuation
  and spaces (`domain/service/bitcoin/SeedTextRules.kt`).
- **No space at the start or at the end.** Spaces inside are fine.

BIP-39 runs the passphrase through Unicode NFKD normalisation before using it. For printable ASCII
that changes nothing, so every wallet derives the same seed from the same visible characters.
- Accented letters and other scripts can have several byte forms that look the same on paper. A
  wallet that handled them differently would restore a different, empty wallet.
- A space at either end is invisible on paper, which is the reason for the second rule.

## Choosing one

- It must be something you can write down exactly, and type exactly, years from now.
- Length and randomness are what make it hard to guess. A few random words from the BIP-39 list,
  rolled with dice as in [SEED-FROM-DICE.md](SEED-FROM-DICE.md), keep to the character rules and are
  easy to write.
- Avoid characters that are easy to confuse in your handwriting (`l` and `1`, `O` and `0`), or
  write them in a way you will read back the same.
- Case matters: `Apple` and `apple` are different passphrases.

## Backing it up

- **If you lose the passphrase, the coins are lost.** The app keeps no copy, and the words alone
  open a different wallet.
- **Keep it on paper,** with its fingerprint written next to it.
- **Decide whether it is stored with the seed words or apart from them.**
  - Together, one find gives both.
  - Apart, a thief needs both, but so does your heir.

  Write down where each part is for whoever must restore it.
- **Test a restore** with the passphrase before you send coins: the fingerprint must match.

## What it protects against, and what it doesn't

- It protects a seed backup that is found or copied without the passphrase.
- It doesn't protect a phone while the wallet is open: the session holds the derived seed.
- It doesn't replace the app's password or the phone's screen lock. Those protect the stored seed
  on the phone ([STRONGBOX.md](STRONGBOX.md)).
