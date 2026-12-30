# Signing checks

Permafrost signs a PSBT only when every check below passes, and then it signs every input. The
checks run before the review offers **Sign**, and again on the same PSBT when you tap it, so the
review and the signer can't disagree. They are in `signer/src/main/java/io/github/yojen7/permafrost/signer/internal/SigningGate.kt`.

## Reading the QR codes

- **PSBTs only:** base64 or hex text, or a `ur:crypto-psbt`, `ur:psbt` or `ur:bytes` that holds
  one. Anything else gets "This QR code doesn't hold a transaction to sign. In Sparrow, open the
  transaction and show it as a QR code." The message never says what the code held.
- **Version 0 only.** A PSBT of another version is refused at the scan, with how to export version 0.
- **No message signing.** A PSBT that carries a BIP-322 message is refused at the scan.
- **Strict parsing:** a PSBT, or any value in it, with bytes left over is refused. Global xpubs that
  don't parse are dropped and the PSBT is read without them, because signing never uses them.
- **Bounded:** an animated code of more than 10,000 parts, a part over 4,096 bytes or a message over
  2 MiB is refused.

## The checks, in order

1. Silent-payment fields (BIP-375, BIP-376) in the global map or on any input or output.
2. The shape of a message-signing request (BIP-322), with its message field or without.
3. An input with no witness UTXO, or whose witness UTXO isn't native SegWit (P2WPKH). This refuses
   Taproot, multisig and legacy inputs.
4. An input that lists this seed's fingerprint with the other network's coin type (1' for a mainnet
   wallet, 0' for a testnet wallet). A transaction carries no network tag.
5. Each input:
   - not finalized;
   - only non-witness UTXO, witness UTXO, partial signature, sighash type and BIP-32 derivation
     fields. Final scripts are refused: on an emptied input they make it a finalized one, and beside
     a signing field the PSBT can't be read;
   - its key derivation names exactly one key of this seed, on the receive or change branch of the
     account in use, and the coin pays that key. When every coin names an address of one other
     account, the refusal says which to switch to (or that the app opens none above 99), and judges
     no output: that account's review does;
   - `SIGHASH_ALL` only;
   - any existing partial signature is for that input's own key.
6. Each output:
   - one of P2PKH, P2SH, P2WPKH, P2WSH, or P2TR with exactly a 32-byte program that is a public
     key;
   - an output the PSBT marks as this wallet's must derive from this wallet's keys: change is
     derived again from the seed, not taken from the PSBT;
   - an output the PSBT marks as this wallet's at address #2,000 or higher on either branch is
     refused ([the 2,000-address bound](#the-2000-address-bound)).
7. A transaction that can never be valid: no inputs or outputs, a repeated or coinbase outpoint, a
   negative amount, an amount or total over 21 million BTC, or outputs worth more than the inputs.
8. Several inputs without every previous transaction. A signature commits only to its own input's
   amount, so without the others' previous transactions the fee can't be checked (the BIP-143 fee
   attack, CVE-2020-14199). With one input, the witness UTXO is accepted without the previous
   transaction: the signature covers its amount. If the PSBT misstates it, the signed transaction
   won't be valid. There is no override.

### What the output rule refuses

- a P2TR output whose 32 bytes aren't a public key (an x-only key, BIP-341), which no one can spend;
- a segwit version 1 output that isn't 32 bytes long;
- segwit versions 2 to 16, which no consensus rule protects yet;
- a version 0 program that isn't 20 or 32 bytes long, which no one can spend;
- a script shaped like an address but written with other bytes;
- `OP_RETURN`, with any amount;
- bare multisig, bare public keys and every other bare script.

The review never presents these as addresses, but for the P2TR output with no key, whose address
is valid: lookalikes are shown as script hex; `OP_RETURN` and other bare scripts are shown as
"Unknown".

### The 2,000-address bound

The app knows addresses #0 to #1,999 on each branch, receive and change. Only an output the PSBT
marks as this wallet's can be recognised further out, and it is refused because your other wallets
may never look that far. An output there that the PSBT doesn't mark looks like a payment to someone
else, and this rule doesn't refuse it. An input further out is still this wallet's coin, and is
signed.

## The review

- The first card reads like a receipt: what is sent, every address it goes to, the network fee and
  the total. The wallet's own outputs follow, each with its address and CHANGE #n or RECEIVE #n.
- The button beside Cancel says "More to check", and only scrolls on, until the end of all these has
  been on the screen. Then it turns into Sign, and takes no tap for half a second.
- Every input, with non-default sequences and any BIP-68 relative lock; the version when it isn't 2;
  the size, the fee rate, and a locktime that isn't 0. The size and fee rate shown before signing are
  estimates. The locktime is marked "not in force" when every sequence is final.
- With one input, a grey note at the end says that the signature covers its amount, and that a PSBT
  which misstates it makes the signed transaction invalid. A refusal has no such note.
- When every output is an address of the account in use, the review says "Moving to your own
  addresses" with their total, and "Leaves this account" with the fee. One output to anyone else,
  even of 0 sats, and it says "You send" as always. So it does with a fee of 0: nothing leaves the
  account then, and the review says "You send 0 sats".
- A fee over 10% of what is sent (or of the outputs' total, when nothing leaves the wallet), or over
  1,000 sats/vB, is shown in red. Signing stays allowed: the button says "Sign with high fee".
- A refusal has a page of its own, "Permafrost won't sign this", and no Sign. It gives the reason, and
  shows the inputs or outputs the reason is about, each with its address. "Show the whole transaction"
  lists every input and output. There a known but unverified fee is labelled "(unverified)", an
  unknown one shows red "Unknown" with the reason, and one that can't be given because the amounts add
  up to more than 21 million BTC shows "Out of range".

## Signing

1. libsecp256k1 signs each input with ECDSA, an RFC 6979 nonce and a low S. When R is high, the app
   grinds as Bitcoin Core's `CKey::Sign` does: first with no extra data, then with a 32-byte
   little-endian counter of 1, 2, …, until the compact R's first byte is below `0x80`.
2. Every signature is verified twice: inside the Bitcoin layer, and by the app against the BIP-143
   hash it works out again from the PSBT as reviewed. If any signature fails, none is released.
3. If the wallet's key closes before the signatures are released, none is released.
4. The signed PSBT is shown as `ur:crypto-psbt` QR codes, with a density control. A single-frame
   signed QR has no playback controls.
