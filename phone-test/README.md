# The phone test

Drives a release build of Permafrost on a real phone, on testnet, and checks what it signs byte for
byte. The unit tests can't show that a real secure element, camera and screen work together; this
does.

> **Only on a phone with no wallet of value in Permafrost.** The script needs the app's storage
> cleared, types passwords that are printed in this repository, and ends with the duress password,
> which erases everything. The seeds are published test seeds: anyone can spend what is sent to
> them.

## What it checks

- Setup with three passwords, under the phone's secure element.
- Import of 12 and 24 words, with and without a passphrase; a wrong passphrase refused.
- Addresses, their QR codes and the export, against known values.
- 13 payments signed, each compared byte for byte with the expected PSBT. Eleven of those are exactly
  what Bitcoin Core signs for the same transaction, and its node accepted and mined them on a
  private network.
- 9 payments that must be refused, with the reason shown, and one with a very high fee.
- A second account, which must refuse the first one's coins; the paper backup check; renaming and
  deleting a wallet.
- A decoy with a wallet of its own beside the main one, then duress: neither password opens anything
  afterwards.
- A restore after that: from the words and the passphrase alone, both accounts are back and sign as
  before.

It doesn't check Sparrow: pair with it and practise on testnet yourself ([user
guide](../docs/USER-GUIDE.md#8-pair-with-sparrow)).

## What you need

- The phone, with USB debugging on for the test, and `adb` on the computer. Turn it off again
  afterwards. Auto-rotate off, and a screen timeout of a few minutes.
- A webcam. Close every other program that uses it, Sparrow included.
- Python 3.10 or later with `pip install opencv-python pillow`, and Java 21.
- ZXing, which reads the QR codes in the webcam's pictures:

  ```
  curl -O https://repo1.maven.org/maven2/com/google/zxing/core/3.5.4/core-3.5.4.jar
  ```

  SHA-256: `71de5d89341b5fcf5dd89da7f44e84d825d0e084cdf3ec77c9abe26b0f0ceb13`

## Run it

Install the release APK you want to test ([BUILD.md](../docs/BUILD.md)), or clear the installed
app's storage. Then:

```
cd phone-test
python phone_test.py --zxing core-3.5.4.jar
```

It takes about 50 minutes. A window shows what to do, the codes for the phone, and what the webcam
sees:

- **One beep:** your turn. Point the phone's back camera at the code, or show its screen to the
  webcam.
- **Two rising beeps:** it was read.
- **Three beeps:** confirm your screen lock on the phone (11 times in all). The script never asks
  for it or sees it.

`+` and `-` change the code's size. With the phone standing between the monitor and the webcam,
nothing has to be held. If it stops, start it again with `--from` and the step named last in
`results/log.txt`; payments that passed aren't repeated.

## Its data

`data/cases.json` lists the wallets and the cases. Each case's folder holds the unsigned PSBT as QR
frames, and `signed.psbt`, the expected result. The app's signatures are deterministic, so the same
PSBT always gives the same bytes.
