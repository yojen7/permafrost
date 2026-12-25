# Accounts and coin control

One seed can hold many separate accounts, numbered 0 to 99 in Permafrost. Each has its own addresses
and its own coins. Most people need only account 0.

## What an account is

An account is a number in a path. Every address of a wallet has one:

| `m` | `/ 84'` | `/ 0'` | `/ 1'` | `/ 0` | `/ 5` |
|---|---|---|---|---|---|
| the seed | native SegWit | Bitcoin (`1'` on testnet) | **the account** | receive (`1` is change) | the address number |

The same words, passphrase, network and account number always give the same addresses, on any phone
and in any wallet that supports BIP-84. Nothing about an account is stored on the chain or in the
seed.

Accounts keep coins apart, not safer: whoever has the words and the passphrase has every account.

**Coins that must never mix with others** get an account of their own, and nothing else is ever sent
to it. Sparrow sends the change back to the same account, and the review on the phone marks it
CHANGE. The fee comes out of the same coins. One transaction can't spend coins of two accounts:
Permafrost refuses it.

## Add, switch and remove

Open the wallet and choose **Accounts**.

- **Add account** offers the next number; minus and plus go to another, or tap the number to type
  one. Take them in order, so that your paper backup needs only the highest one, and write that down
  each time.
- **Tap an account** to put it in use and go back to the wallet, which says "Account 1 is active".
  Addresses, Export to Sparrow and signing all work on the account in use, and only on that one. Its
  number is at the top of each of those screens.
- **The bin** takes the number off the list, after two questions and without your password. It deletes
  no key and moves no coins: add the same number again, and the account is back with everything on it.
  The account in use can't be removed.

Permafrost shows no balances: it has no network, so it can't know what an account holds. Look in
Sparrow before you remove one.

## One Sparrow wallet for each account

1. On the phone, put the account in use and choose **Export to Sparrow**.
2. In Sparrow, make a new wallet from it ([section 8](USER-GUIDE.md#8-pair-with-sparrow) of the
   guide). Give it a name that says which account it is, such as "Savings, account 1".
3. Compare receive address #0 on both: the phone shows it under the QR code.

Each export shows Sparrow that one account's addresses, not the others'.

For one total of all your accounts, open all their wallets in Sparrow and choose **View**, then **Show
All Wallets Summary**. It adds up every wallet that is open, so close any that don't belong to this
seed.

## Send chosen coins (coin control)

You choose the coins in Sparrow; the phone shows you what was chosen.

1. In Sparrow, open the wallet of the account that holds the coins, and its **UTXOs** tab.
2. Select the coins and click **Send Selected**. Fill in the address, the amount and the fee, and
   create the transaction.
3. On the phone, put the same account in use, and scan.
4. In the review, read what you send, and to which addresses, as always. Then scroll down and check
   that **Inputs** lists the coins you chose and no others.

To leave no change, send the whole of the selected coins (**Max**).

## Move coins from one account to another

1. In Sparrow, take a receive address from the wallet of the account that is to get the coins.
2. On the phone, put that account in use, and find the address under **Addresses**. Compare every
   character.
3. Put the account that holds the coins in use again.
4. Send as above, to that address.

The review shows it as something you send, not as RECEIVE: Permafrost recognises only the addresses
of the account in use. That is why step 2 comes first.

Moving coins between accounts shows on the chain that they belong together.

## Restore

The words bring back every account, but not how many there were. Permafrost can't look for coins, so
it can't tell which accounts you used: your paper has to.

1. Import the seed with the same network and passphrase. As **Highest account number**, choose the
   highest you used. The wallet then has all of them, from 0 up.
2. Compare one address of each with your paper or with Sparrow.

**Keep two records of your accounts:** the highest number on your paper backup, and a backup of your
Sparrow wallets, which show what each account holds and can't spend it. With neither, nothing is
lost but time: import with a number that is surely high enough, export each account to Sparrow, and
see which have a history. Accounts above 99 need another wallet.
