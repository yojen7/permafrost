// Copyright 2008 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, moved into Permafrost's package with
// the code it tests; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import java.io.ByteArrayOutputStream;

/**
 * Class that lets one easily build an array of bytes by appending bits at a time.
 *
 * @author Sean Owen
 */
public final class BitSourceBuilder {

  private final ByteArrayOutputStream output;
  private int nextByte;
  private int bitsLeftInNextByte;

  public BitSourceBuilder() {
    output = new ByteArrayOutputStream();
    nextByte = 0;
    bitsLeftInNextByte = 8;
  }

  public void write(int value, int numBits) {
    if (numBits <= bitsLeftInNextByte) {
      nextByte <<= numBits;
      nextByte |= value;
      bitsLeftInNextByte -= numBits;
      if (bitsLeftInNextByte == 0) {
        output.write(nextByte);
        nextByte = 0;
        bitsLeftInNextByte = 8;
      }
    } else {
      int bitsToWriteNow = bitsLeftInNextByte;
      int numRestOfBits = numBits - bitsToWriteNow;
      int mask = 0xFF >> (8 - bitsToWriteNow);
      int valueToWriteNow = (value >>> numRestOfBits) & mask;
      write(valueToWriteNow, bitsToWriteNow);
      write(value, numRestOfBits);
    }
  }

  public byte[] toByteArray() {
    if (bitsLeftInNextByte < 8) {
      write(0, bitsLeftInNextByte);
    }
    return output.toByteArray();
  }

}