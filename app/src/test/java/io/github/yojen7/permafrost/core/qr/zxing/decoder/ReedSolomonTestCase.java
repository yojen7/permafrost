/*
 * Copyright 2013 ZXing authors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed with the code it tests and
// moved into Permafrost's package with it; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import io.github.yojen7.permafrost.core.qr.zxing.common.GenericGF;
import io.github.yojen7.permafrost.core.qr.zxing.encoder.ReedSolomonEncoder;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Random;

/**
 * @author Rustam Abdullaev
 *
 * Changed for Permafrost (yojen7, 2026): only the QR code field is left, so only its tests.
 */
public final class ReedSolomonTestCase extends Assert {

  private static final int DECODER_RANDOM_TEST_ITERATIONS = 3;
  private static final int DECODER_TEST_ITERATIONS = 10;

  @Test
  public void testQRCode() {
    // Test case from example given in ISO 18004, Annex I
    testEncodeDecode(GenericGF.QR_CODE_FIELD_256,
        new int[] {
          0x10, 0x20, 0x0C, 0x56, 0x61, 0x80, 0xEC, 0x11,
          0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11
        },
        new int[] {
          0xA5, 0x24, 0xD4, 0xC1, 0xED, 0x36, 0xC7, 0x87,
          0x2C, 0x55
        });
    testEncodeDecode(GenericGF.QR_CODE_FIELD_256,
        new int[] {
          0x72, 0x67, 0x2F, 0x77, 0x69, 0x6B, 0x69, 0x2F,
          0x4D, 0x61, 0x69, 0x6E, 0x5F, 0x50, 0x61, 0x67,
          0x65, 0x3B, 0x3B, 0x00, 0xEC, 0x11, 0xEC, 0x11,
          0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11, 0xEC, 0x11
        },
        new int[] {
          0xD8, 0xB8, 0xEF, 0x14, 0xEC, 0xD0, 0xCC, 0x85,
          0x73, 0x40, 0x0B, 0xB5, 0x5A, 0xB8, 0x8B, 0x2E,
          0x08, 0x62
        });
    // real life test cases
    // synthetic test cases
    testEncodeDecodeRandom(GenericGF.QR_CODE_FIELD_256, 10, 240);
    testEncodeDecodeRandom(GenericGF.QR_CODE_FIELD_256, 128, 127);
    testEncodeDecodeRandom(GenericGF.QR_CODE_FIELD_256, 220, 35);
  }

  public static void corrupt(int[] received, int howMany, Random random, int max) {
    BitSet corrupted = new BitSet(received.length);
    for (int j = 0; j < howMany; j++) {
      int location = random.nextInt(received.length);
      int value = random.nextInt(max);
      if (corrupted.get(location) || received[location] == value) {
        j--;
      } else {
        corrupted.set(location);
        received[location] = value;
      }
    }
  }

  private static void testEncodeDecodeRandom(GenericGF field, int dataSize, int ecSize) {
    assertTrue("Invalid data size for " + field, dataSize > 0 && dataSize <= field.getSize() - 3);
    assertTrue("Invalid ECC size for " + field, ecSize > 0 && ecSize + dataSize <= field.getSize());
    ReedSolomonEncoder encoder = new ReedSolomonEncoder(field);
    int[] message = new int[dataSize + ecSize];
    int[] dataWords = new int[dataSize];
    int[] ecWords = new int[ecSize];
    Random random = getPseudoRandom();
    int iterations = field.getSize() > 256 ? 1 : DECODER_RANDOM_TEST_ITERATIONS;
    for (int i = 0; i < iterations; i++) {
      // generate random data
      for (int k = 0; k < dataSize; k++) {
        dataWords[k] = random.nextInt(field.getSize());
      }
      // generate ECC words
      System.arraycopy(dataWords, 0, message, 0, dataWords.length);
      encoder.encode(message, ecWords.length);
      System.arraycopy(message, dataSize, ecWords, 0, ecSize);
      // check to see if Decoder can fix up to ecWords/2 random errors
      testDecoder(field, dataWords, ecWords);
    }
  }

  private static void testEncodeDecode(GenericGF field, int[] dataWords, int[] ecWords) {
    testEncoder(field, dataWords, ecWords);
    testDecoder(field, dataWords, ecWords);
  }

  private static void testEncoder(GenericGF field, int[] dataWords, int[] ecWords) {
    ReedSolomonEncoder encoder = new ReedSolomonEncoder(field);
    int[] messageExpected = new int[dataWords.length + ecWords.length];
    int[] message = new int[dataWords.length + ecWords.length];
    System.arraycopy(dataWords, 0, messageExpected, 0, dataWords.length);
    System.arraycopy(ecWords, 0, messageExpected, dataWords.length, ecWords.length);
    System.arraycopy(dataWords, 0, message, 0, dataWords.length);
    encoder.encode(message, ecWords.length);
    assertDataEquals("Encode in " + field + " (" + dataWords.length + ',' + ecWords.length + ") failed",
                     messageExpected, message);
  }

  private static void testDecoder(GenericGF field, int[] dataWords, int[] ecWords) {
    ReedSolomonDecoder decoder = new ReedSolomonDecoder(field);
    int[] message = new int[dataWords.length + ecWords.length];
    int maxErrors = ecWords.length / 2;
    Random random = getPseudoRandom();
    int iterations = field.getSize() > 256 ? 1 : DECODER_TEST_ITERATIONS;
    for (int j = 0; j < iterations; j++) {
      for (int i = 0; i < ecWords.length; i++) {
        if (i > 10 && i < ecWords.length / 2 - 10) {
          // performance improvement - skip intermediate cases in long-running tests
          i += ecWords.length / 10;
        }
        System.arraycopy(dataWords, 0, message, 0, dataWords.length);
        System.arraycopy(ecWords, 0, message, dataWords.length, ecWords.length);
        corrupt(message, i, random, field.getSize());
        try {
          decoder.decode(message, ecWords.length);
        } catch (ReaderException e) {
          // fail only if maxErrors exceeded
          assertTrue("Decode in " + field + " (" + dataWords.length + ',' + ecWords.length + ") failed at " +
                         i + " errors: " + e,
                     i > maxErrors);
          // else stop
          break;
        }
        if (i < maxErrors) {
          assertDataEquals("Decode in " + field + " (" + dataWords.length + ',' + ecWords.length + ") failed at " +
                           i + " errors",
                           dataWords,
                           message);
        }
      }
    }
  }

  private static void assertDataEquals(String message, int[] expected, int[] received) {
    for (int i = 0; i < expected.length; i++) {
      if (expected[i] != received[i]) {
        fail(message + ". Mismatch at " + i + ". Expected " + arrayToString(expected) + ", got " +
             arrayToString(Arrays.copyOf(received, expected.length)));
      }
    }
  }

  private static String arrayToString(int[] data) {
    StringBuilder sb = new StringBuilder("{");
    for (int i = 0; i < data.length; i++) {
      sb.append(String.format(i > 0 ? ",%X" : "%X", data[i]));
    }
    return sb.append('}').toString();
  }

  private static Random getPseudoRandom() {
    return new Random(0xDEADBEEF);
  }

}
