# User guide

Permafrost signs. Sparrow, on another computer, keeps a watch-only copy of your wallet, builds the
transactions and broadcasts them. The two exchange transactions only as QR codes.

## 1. The phone

- Android 15 or later: Permafrost doesn't install on anything older.
- A StrongBox secure element, a 64-bit ARM processor and a back camera.
- A screen lock: a PIN, pattern or password. Permafrost always asks for the screen lock itself,
  never for a fingerprint or a face.

Without StrongBox, the app says "This device can't run Permafrost". Without a screen lock, it says
"Set a screen lock first" and explains how to set one. To check a phone first: with USB debugging on,
`adb shell pm list features` lists `android.hardware.strongbox_keystore` on a phone that reports
StrongBox.

Use the phone for nothing else: no accounts signed in, no SIM, and Wi-Fi, Bluetooth, NFC and mobile
data off. Choose a screen lock that is hard to guess. The app stays upright however you hold the
phone.

The stored wallet is locked to this phone's secure element and its screen lock. It can be lost for
good if the screen lock is removed or reset without the old one, if the system is downgraded, after
a factory reset, or in other ways. Changing your PIN normally or installing a system update should
keep it. After a loss, Permafrost says "The stored wallet can't be opened any more" and offers
**Start over**; your paper backup is then the only copy. Uninstalling the app or clearing its storage
erases the wallet too.

Install Permafrost as [BUILD.md](BUILD.md) says.

## 2. Roll a seed with dice

Permafrost doesn't generate seeds. You roll the seed on paper with one six-sided die, away from
cameras and from any device that is online. You need the English BIP-39 word list, numbered 1 to
2048.

| Seed | Rolls | Words from rolls | Rolls for the last word | Last-word candidates |
|---|---:|---:|---:|---:|
| 12 words | 128 | 11 | 7 | 128 |
| 24 words | 256 | 23 | 3 | 8 |

1. **One roll is one bit:** odd is 1, even is 0. Every roll counts as it falls: never roll again
   or skip one.
2. **Each of the first 11 (or 23) words:** roll 11 times, and write the bits left to right under the
   place values `1024 512 256 128 64 32 16 8 4 2 1`. Add the values that have a 1 under them, then
   add 1: that is the word's line number. For example, `0 0 1 0 1 1 0 0 0 0 1` is
   256 + 64 + 32 + 1 = 353, so line 354.
3. **The last word's bits:** roll 7 more times (or 3), and work out their value **v** with the
   place values 64, 32, 16, 8, 4, 2, 1 (or 4, 2, 1).

The app works out the last word once it is set up (section 4).

## 3. Set up the app

The first page says how the stored wallet can be lost. Tap **I have my paper seed**, also if only the
last word is still missing. The next page is for the app password, and the last for two extra ones:

- **App password:** like every new password, it needs at least 8 printable ASCII characters
  (letters A to Z and a to z, digits, punctuation and spaces). Someone with the phone and its
  screen lock has only this password left to guess, and your passphrase if you use one.
- **Decoy password,** if you want one: it opens a separate vault, empty until you import a wallet
  into it. Give it a seed of its own, with its own paper backup, never your main seed.
- **Duress password,** if you want one: typed at unlock, it destroys the main and decoy vaults
  and opens its own, which holds a throwaway wallet made at setup. On screen it is an ordinary
  unlock. Your paper backup still restores your wallet. **Never send coins to the throwaway
  wallet:** nobody has its seed words, and the app can't show them. The other vaults are gone only
  once the home screen shows; the [security model](SECURITY-MODEL.md#the-duress-password) lists what
  can remain.

The three passwords must differ. Make the duress password nothing like the others, so that no typo
gives it. Decoy and duress vaults can be made at setup only, and the duress password can't be changed
or removed before it is used. Setup asks for the screen lock once for each password. Leaving the app
before setup is done empties the fields.

Know your wallet by its fingerprint. If the home screen shows no wallet, or one whose fingerprint
isn't on your paper, you typed another of your passwords. Don't receive to that wallet, don't export
it, and don't judge your paper by its **Check paper backup**. Before the first import the
main and decoy vaults look the same: import right after setup, or be sure you typed the app password.

To unlock, type the app password, then confirm the screen lock. Leaving the app locks it, and so does
the padlock on the home screen and on the wallet's. The phone's Back closes an open wallet and locks
as well, but asks first. The tenth wrong password since the last unlock with the app password or the
duress password erases everything.

**Settings**, **Change password** changes the password of the vault that is open, a decoy's included.
Keep all three different: a decoy changed to the app password hides the main wallet, and one changed
to the duress password destroys the other vaults at unlock.

A wallet set up by a version before 1.0.0-rc3 isn't supported. Check your paper backup in the old
app, and open the wallet once typing the passphrase from your paper. Then uninstall it, install this
one, and restore from paper.

## 4. The last word

1. On the home screen, tap **Calculate a missing last word**. Once there is a wallet, it is
   **Settings**, **Calculate last word**.
2. Choose **11 words** or **23 words**, type them on the app's own keyboard, and tap **Calculate**.
3. The possible last words are in the order of v, numbered across: take number v + 1.
4. Check it on paper: if the chosen word is on line L, then (L − 1) divided by 16 (or by 256 for 24
   words), rounded down, must equal v.

Write all the words in order, numbered, in block letters. Destroy the roll sheets, or keep them as
safe as the words: they are the seed.

## 5. Import

1. On the home screen, choose **Import wallet**, and **12 words** or **24 words**.
2. **Testnet** is for test runs. Leave **Highest account number** at 0 for a new wallet. To restore
   one that used accounts 0 to 3, choose 3.
3. Type the words on the app's own keyboard: the first letters, four at most, then tap the word above
   the keys. To change a word, tap it and type another in its place. The two arrows number the words
   across or down, as on your paper. A seed whose checksum fails is refused.
4. If you use a passphrase, turn on **This seed has a passphrase** and type it twice (section 6).
5. Compare the fingerprint with your paper, or write it down, and tap **Import wallet**.

The import warns when the words are a published example seed, repeat words far more than a random
seed does, or follow a simple byte pattern. On testnet you can go on. On mainnet, **Next** stays
off until you turn on **I understand, and I want this seed on mainnet**. No warning doesn't mean
the seed is random.

A vault holds one wallet, and its network is set at import. To go from a testnet wallet to your
mainnet seed, delete the testnet wallet first (section 11).

Write down, next to the words: the network, the highest account number you use, the master
fingerprint, and the first receive address of each account you fund. A restore needs the network and
the account number; the fingerprint and the addresses confirm it.

Before you fund the wallet, run **Check paper backup** (section 11), reading the words from your
paper.

## 6. The passphrase

A BIP-39 passphrase turns the same words into a different wallet. Permafrost never saves it: you
type it on the home screen each time you open the wallet.

- **Characters:** printable ASCII only (space to `~`), with no space at the start or the end, so
  that every wallet derives the same seed from what you wrote down.
- **Checked by fingerprint:** the right one shows a tick, "Gives this wallet's fingerprint". One that
  gives another master fingerprint is refused when you tap **Open wallet**, so a typo doesn't open an
  empty wallet. The fingerprint is 4 bytes and can match by chance: compare the first receive address
  after a restore.
- **A lost passphrase loses the coins.** Keep it on paper. Stored with the words, one find gives
  both; stored apart, a thief needs both, and so does your heir.
- **Test what you wrote.** Before you fund the wallet, and before you update the app, lock
  Permafrost and open the wallet once, typing the passphrase from your paper, not from memory.
  **Check paper backup** checks only the words. If the home screen has no field for a passphrase, the
  wallet was imported without one: delete it and import it again.

## 7. Accounts and addresses

A wallet can hold several accounts, numbered 0 to 99, all from the same seed (**Accounts** on the
wallet's screen). Export and signing use only the account in use: to spend another account's
coins, switch to it. [ACCOUNTS.md](ACCOUNTS.md) has more: what an account is, choosing the coins to
send, moving coins between accounts, and restoring them.

**Addresses** shows the account's receive and change addresses, 20 at a time, up to number 1,999; tap
one for its QR code. Permafrost doesn't track which addresses have been used: use a new one for each
payment. Before you give out a receive address from Sparrow, find it under **Addresses** on the
phone and compare every character: the computer could show someone else's.

## 8. Pair with Sparrow

Point Sparrow at your own Bitcoin Core node or your own Electrum server. A public server learns
every address of your wallet.

1. On the phone, open the wallet and choose **Export to Sparrow**. The phone shows the account's
   watch-only descriptor as a QR code; **Show as text** shows the same as text.
2. In Sparrow, choose **New Wallet**, **Airgapped Hardware Wallet**, then **Jade**, and scan the QR
   code. Sparrow labels the keystore "Jade": that is expected.
3. Compare receive address #0 in Sparrow with the one under the QR code on the phone, every
   character.

Pair through the Jade pane: a transaction with more than one input is signed only when its PSBT
carries the previous transaction of every input, and Sparrow includes them for a keystore imported
that way (as Sparrow 2.5.7's source reads; Permafrost can't check what Sparrow does).

Practise on testnet first, with a testnet wallet and Sparrow in testnet mode.

## 9. Sign

1. In Sparrow, make the transaction on the **Send** tab, click **Create Transaction**, then
   **Show QR**.
2. On the phone, open the wallet, choose **Sign a transaction**, and scan.
3. Read the review on the phone, not on the computer: what you send, every address it goes to, the
   fee, the total, and what comes back to you. The button says **More to check** until the end of
   that has been on the screen; it can't tell what you have read. Compare each address and amount
   with what the person you are paying gave you, not with Sparrow: a hostile computer shows the same
   wrong address in both places. Your own outputs come after the total, marked CHANGE or RECEIVE
   with their index: one far above the addresses you have used is a reason to stop. When all outputs
   are yours, the review says "Moving to your own addresses" instead of "You send" (with a fee of 0,
   "You send 0 sats"). The size and fee rate shown before signing are estimates. A fee over 10% of
   what you send (of all the outputs, when nothing leaves the wallet), or over 1,000 sats/vB, shows
   in red, and the button says **Sign with high fee**.
4. Tap **Sign**. The app checks everything again, signs every input, verifies every signature, and
   shows the signed PSBT as QR codes. A signed PSBT that fits in one frame has no playback controls.
5. In Sparrow, click **Scan QR** and scan the phone. Then click **Broadcast Transaction**.

Every scan is a new transaction: read the whole review again. Before you sign a payment a second
time, check that the first wasn't broadcast.

## 10. When it refuses

Some codes are refused as they are scanned, before any review:
- a QR code that holds no PSBT: "This QR code doesn't hold a transaction to sign. In Sparrow, open
  the transaction and show it as a QR code.";
- a PSBT of any version but 0: export it as version 0;
- a message-signing request (BIP-322) that carries its message.

Otherwise the phone says "Permafrost won't sign this" in place of the review, and why. When the reason
concerns particular inputs or outputs, it shows each with its number, amount and address. **Show the
whole transaction** lists the rest. There is no **Sign**, and no signed transaction is released. The
usual reasons:
- **Several inputs without their previous transactions:** the fee can't be checked. Pair through
  the Jade pane (section 8) and export the PSBT again.
- **A coin of another account of this seed:** "This coin belongs to account 1." Switch to that account
  and scan the same code again. Permafrost opens accounts 0 to 99, and none above.
- **A coin that isn't this wallet's.**
- **An output that isn't one of the five standard address types,** such as `OP_RETURN` or a bare
  script.
- **An output the PSBT marks as yours at address #2,000 or higher.** One there that the PSBT
  doesn't mark is not refused: it looks like a payment to someone else.
- **An input that lists this seed's fingerprint with the other network's coin type.** A PSBT carries
  no network of its own, so testnet, testnet4, signet and regtest all count as testnet.

[SIGNING-CHECKS.md](SIGNING-CHECKS.md) lists every check.

## 11. Back up, and check the backup

Your paper backup (the words, and the passphrase if you use one) is the only copy that outlives the
phone. The app never shows the seed.

To check the paper: open the wallet, choose **Check paper backup**, pick the number of words (12 or
24), type them and tap **Check**. The app compares them with the stored entropy (the bits the words
encode), wipes them, and says only "Your paper matches" or "No match". It doesn't check the
passphrase.

Once the wallet holds coins, never check a backup by deleting the wallet and importing it again. If
the paper is wrong, that deletes the only correct copy.

**Settings**, **Delete wallet** removes the wallet from the vault that is open, after your app
password. The vault, its password and the phone's key stay.

Keep the backup in more than one place, safe from fire and water. Leave your heirs a note of what
exists and where, without the secrets.

## 12. Recover

- **The phone is lost or broken, or its key is gone.** The coins stay on the chain. Restore from the
  paper on a new phone with Permafrost, or in any wallet that takes English BIP-39 words and BIP-84,
  with the same passphrase, network and accounts. Check one address of each
  funded account. Type the words only into an offline signer: once they are typed into a phone or
  computer that is online, treat the seed as exposed and move the coins to a new one.
- **Unlock says "The phone's storage or its secure chip didn't answer",** or the app stays on
  "Couldn't check the stored wallet" or "Cleanup incomplete": free some space, restart the phone and
  try again. If that never helps, clear Permafrost's storage in the system settings, which erases
  the stored wallet, then set it up again from the paper.
- **You typed the duress password by mistake.** The main and decoy vaults are gone from this phone,
  but the coins stay on the chain. Clear Permafrost's storage in the system settings, set it up again
  and import from the paper.
- **Coins seem to be missing in Sparrow,** after a restore or after a payment. Sparrow looks only so
  many addresses past the last one used. On its **Settings** tab, open **Advanced**, raise the gap
  limit to 2,000 and apply: loading takes longer. That covers every address your change can be at,
  because Permafrost refuses to sign when yours would go to #2,000 or higher.
- **The paper is lost.** Treat the seed as exposed. While this phone can still sign: make a new
  seed, set it up on a second signer, and send everything to the new wallet from this phone. Delete
  the old wallet only once those transactions have confirmed and every account you used is empty.
- **The phone is taken while Permafrost is locked.** A thief needs your app password, and your
  screen lock for every guess, and the tenth wrong password erases everything. If both may be known,
  move the coins to a new seed. While Permafrost is open it signs without asking for a password, so
  lock it before you put the phone down.
- **Permafrost shows setup, and you didn't expect it.** Don't type your seed: another app could have
  taken its place. Install your own APK again from the computer first. If the phone refuses it, or
  then shows a second Permafrost, the app you opened isn't yours.
