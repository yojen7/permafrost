# The companion setup: Sparrow and your own node

Code paths are relative to `app/src/main/java/io/github/yojen7/permafrost/`.

Permafrost signs. It doesn't know your balance, doesn't build transactions, and doesn't talk to the
network. A companion computer does those things. It runs Sparrow, which:
- holds a watch-only copy of your wallet;
- builds unsigned transactions (PSBTs);
- broadcasts the signed ones.

QR codes are the only link between the phone and the computer.

The Sparrow steps below were checked against Sparrow 2.5.7's source code. The signing round trip was
run against Bitcoin Core on regtest, with the app on an emulator.

<!-- PENDING: the live Sparrow test (one pairing through the Jade pane and one signing round trip, from the device round on testnet). Until it is done, these Sparrow steps are from Sparrow's source, not from a run. -->

## Your own node

Sparrow needs a server to see your addresses and balances, and a public server learns them. Point
Sparrow at your own Bitcoin Core node instead, or at your own Electrum server (for example Fulcrum)
that indexes your node:
- **Your xpub stays on your machines.** The account xpub you give Sparrow reveals every public key
  and address of the account ([QUANTUM.md](QUANTUM.md)). With your own server, that list stays
  between your Sparrow and your server.
- **Your node checks the balance.** It checks every block and transaction against Bitcoin's rules
  itself, so the balance Sparrow shows rests on your node's checks.
- **Your node serves the network.** It relays transactions and serves blocks to other nodes.
- **A separate machine** keeps the node's always-online exposure apart from the computer you use to
  build transactions.

How to set up and harden the node is your choice, and outside these docs.

## One-time pairing

1. **On the phone:** open your wallet, then **Export to Sparrow**. The phone shows a QR code of the
   account's `wpkh` output descriptor, as `ur:crypto-output`, with the descriptor and its checksum
   as text under it.
2. **In Sparrow:** choose **New Wallet**, then **Airgapped Hardware Wallet**, then **Jade**, and
   scan the QR code. Sparrow then labels the keystore "Jade", and that is expected: the phone's own
   hint says the same.

   **Why Jade:**
   - When Sparrow shows a PSBT as a QR code from the transaction tab, it drops each P2WPKH input's
     previous transaction. It keeps them only when the PSBT has more than one input and the
     keystore type is Krux or Jade.
   - Permafrost signs a transaction of several inputs only when it has every previous transaction,
     because without them it can't check the fee ([SIGNING-CHECKS.md](SIGNING-CHECKS.md), check 8).
   - Sparrow's Krux pane can't read Permafrost's export, because it wraps the text in `sh()`
     (`feature/transaction/ScanPSBTViewModel.kt`). So the Jade pane is the one that works.

   Don't create the wallet as a plain xpub with a made-up fingerprint. Its PSBTs would carry the
   wrong fingerprint, and Permafrost refuses inputs that aren't this wallet's.
3. **Connect Sparrow to your server:** in Sparrow's settings, under **Server**, choose your own
   Electrum server, or your Bitcoin Core node. Use **Test Connection**.
4. **Check an address on both screens.**
   - In Sparrow, choose **Receive**, then **Get Next Address**.
   - On the phone, choose **Addresses**, **Receive**, `#0`.
   - Compare every character, not only the start and the end.

## The signing round trip

1. **Build the transaction in Sparrow.** Create it on the **Send** tab, and click **Create
   Transaction**. In the signatures area, click **Show QR**: Sparrow shows the unsigned PSBT as an
   animated QR code.
2. **Scan it on the phone.** Open the wallet, choose **Sign a transaction**, and "Point the camera at
   the transaction QR code in Sparrow." The screen shows "Reading animated code" with a percentage.
3. **Review it on the phone.** The review shows:
   - what is being sent, the network fee and the total;
   - every output, with its address and badges such as CHANGE or RECEIVE with its index;
   - every input, the size, the fee rate and the locktime.

   Outputs are numbered from 0, as in Sparrow. Sparrow shuffles the outputs, so the change isn't
   always last.
   - **Trust the phone's screen, not the computer's.** Check every output address and every amount
     here.
   - **Fee warning:** if the fee is over 10% of what you send, or over 1,000 sat/vB, a red warning
     shows. You can still sign.
   - **A refusal:** the title is "Permafrost won't sign this", the reason names the inputs or
     outputs, and Sign is disabled. [SIGNING-CHECKS.md](SIGNING-CHECKS.md) lists every refusal.
4. **Sign.** Tap **Sign**. The app then:
   - runs every check again;
   - signs every input;
   - verifies every signature;
   - shows the signed PSBT with "Scan this with Sparrow.", "Part n of N" and a QR density control.
5. **Scan it back in Sparrow.** In the same transaction tab, click **Scan QR** and hold the phone up
   to the webcam. Sparrow merges the signatures.
6. **Broadcast.** Click **Broadcast Transaction** in Sparrow, which sends it through your own
   server.
7. **On the phone,** tap **Done** or **Sign another**.

## Limits to know

- **Several inputs need the previous transactions.** If you get the refusal, the app tells you how:
  "In Sparrow, import this wallet's keystore through the Jade pane (Airgapped Hardware Wallet, then
  Jade), so the PSBTs it exports include them, and export this PSBT again."
- **Addresses 0 to 1,999 on each branch.** A transaction that pays this wallet at index 2,000 or
  more is refused. Sparrow's default gap limit is 20, so a personal wallet reaches index 2,000 on
  one branch only after about 2,000 used addresses there.
- **PSBT version 0 only.** Sparrow writes version 0. Bitcoin Core's own wallet writes version 2
  unless you pass `psbt_version=0`.
- **Testnet:** pair a testnet wallet (More options, Testnet, at import) with Sparrow started in
  testnet mode. A testnet PSBT shown to a mainnet wallet is refused, and so is the reverse.
