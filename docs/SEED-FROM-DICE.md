# Making a seed with dice

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/`.

Permafrost never generates a seed: it has no create-wallet flow and no entropy screen. You make the
seed with a die, a pencil and paper. Then Permafrost's **Calculate last word** tool, on the offline
phone, finishes it.

## What you need

- **One six-sided die.**
  - This method uses only odd or even, which a slight lean of the die affects less than it would
    the full face.
  - A die with rounded corners and drilled pips can lean slightly towards some faces. A casino-style
    die with flat corners and no drilled pips leans less towards some faces.
- **Pencil and paper.** Work away from cameras and other people, and away from any computer or phone
  that is online.
- **The English BIP-39 word list,** printed or written out with line numbers 1 to 2048. Permafrost
  accepts English words only (`domain/service/bitcoin/SeedTextRules.kt`).
- **Permafrost**, installed and set up on the offline phone.

## How many rolls

Each word stands for 11 bits:
- a seed of 12 words holds 128 bits of entropy and a 4-bit checksum;
- a seed of 24 words holds 256 bits of entropy and an 8-bit checksum.

| Seed | Bits you roll | Words from rolls | Bits in the last word | Checksum bits | Candidates for the last word |
|---|---|---|---|---|---|
| 12 words | 128 | 11 words × 11 = 121 | 7 | 4 | 2⁷ = 128 |
| 24 words | 256 | 23 words × 11 = 253 | 3 | 8 | 2³ = 8 |

One roll gives one bit: **odd is 1, even is 0.** A die face carries about 2.58 bits, so this uses
less than half of each roll. In exchange, it needs no conversion table, and every bit is equally
likely. A 12-word seed takes 128 rolls; a 24-word seed takes 256.

## Step 1. The first 11 (or 23) words

Draw a grid with 11 columns, and write these place values above the columns:

`1024  512  256  128  64  32  16  8  4  2  1`

For each word:
1. Roll 11 times. Write 1 for odd and 0 for even, left to right, one per column.
2. Add up the place values of the columns that hold a 1. The sum is 0 to 2047.
3. **Add 1.** That is the word's line number on a list numbered 1 to 2048.
4. Write the word next to the row.

For example, rolls that give `0 0 1 0 1 1 0 0 0 0 1` have 1s under 256, 64, 32 and 1, which add up
to 353. Adding 1 gives line 354.

Repeat for words 1 to 11, or 1 to 23.

## Step 2. The bits of the last word

1. Roll 7 more times for a 12-word seed, or 3 more times for a 24-word seed.
2. Write the bits.
3. Work out their value with the place values 64, 32, 16, 8, 4, 2, 1 (or 4, 2, 1).

Call the value **v**. It is 0 to 127, or 0 to 7.

## Step 3. Calculate last word, on the phone

1. In Permafrost, open **Settings**, then **Tools**, then **Calculate last word**.
2. Choose **11 words** or **23 words**.
3. Type your words on the app's own keyboard. The screen says: "Type the first words of a seed.
   Permafrost lists every word that can end it."
4. Tap **Calculate**. The app lists "Possible last words (128)" or "Possible last words (8)". If a
   word is wrong, it says "No valid last word. Check the words."
5. Count down the list to entry number **v + 1**, and write that word down as your last word. The
   list is in the order of the free bits: entry 1 is v = 0, entry 2 is v = 1, and so on
   (`domain/service/bitcoin/Bip39Seed.kt`, `lastWords`).

The list comes from the same word list and checksum code that the import uses. The words you typed
are wiped from the screen's memory when you leave it.

**Check your pick on paper.** Find the chosen word's line number L on the 1-to-2048 list.
- For 12 words: (L − 1) divided by 16, rounded down, must equal v.
- For 24 words: (L − 1) divided by 256, rounded down, must equal v.

This works because the candidates are the words whose first bits are your rolled bits, and the last
4 (or 8) bits of each are its checksum.

## Step 4. Write the backup

- Write all 12 or 24 words in order, numbered, in clear block letters, and check each against the
  word list.
- Also write down the master fingerprint the app shows after import (step 5). It isn't secret on its
  own, and it lets you confirm a restore later.
- Destroy the roll sheet and the grid, or keep them only with the same protection as the words:
  they are the seed.

## Step 5. Import

1. On the phone, start an import, and answer "How many words?" with 12 or 24.
2. Under **More options**:
   - **Testnet** is for test runs only;
   - leave the account number at 0 unless you know you need another: "Most wallets use account 0."
3. Type the words under "Enter your seed words", on the app's keyboard. A wrong word or a failed
   checksum is refused: "These words don't form a valid seed. Check each word."
4. If you use a passphrase, read [PASSPHRASE.md](PASSPHRASE.md) before this step.

**The published-seed warning.** If the words are a published example seed, the import warns you:
"This is a published example seed. Anyone can find it and take coins sent to it: use it only for
tests." It also warns when the words repeat far more than a randomly made seed's would, or when the
entropy's bytes follow a simple pattern. The warnings don't block the import, so that test seeds can
still be used (`domain/service/bitcoin/KnownSeeds.kt`).

## Step 6. Test the backup before you send coins to it

1. **Check the paper against the wallet:** **Check paper backup** on the wallet's screen. Type the
   words from the paper; the app answers only whether they match
   ([BACKUP-AND-RECOVERY.md](BACKUP-AND-RECOVERY.md)).
2. Note the master fingerprint and the first receive address on the phone.
3. Pair the wallet with Sparrow ([COMPANION-SETUP.md](COMPANION-SETUP.md)), and check the same
   address there.
4. **A full restore test, only while the wallet holds no coins:** delete the wallet (**Settings**,
   **Danger zone**, **Delete wallet**), and import it again from your paper. The fingerprint and
   the first address must match. Once coins are on the wallet, use step 1 instead: if the paper
   were wrong, deleting the wallet would lose the only correct copy.

## Mistakes to avoid

- Rolling again, or skipping a roll, because you don't like the result. Every roll counts as it
  falls.
- Choosing words yourself, or "fixing" a word to one you like. People choose words far from evenly.
- Writing the bits right to left on one row and left to right on another. Keep one direction.
- Forgetting to add 1 to the sum: line numbers start at 1, and the sum at 0.
- Typing the words, the rolls or the grid into any computer, phone or app other than Permafrost on
  the offline phone. Taking photos of them.
- Using a word from another language's list. Permafrost refuses it.
- Skipping the restore test.

## Recovery

The paper backup is the only copy that outlives the phone. Any BIP-39 wallet that supports English
words and BIP-84 can restore it. [BACKUP-AND-RECOVERY.md](BACKUP-AND-RECOVERY.md) covers what to do
if the phone, its key or the paper is lost.
