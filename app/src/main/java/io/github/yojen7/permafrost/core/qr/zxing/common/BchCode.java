/*
 * Copyright 2008 ZXing authors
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

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed to the QR code Permafrost
// reads and writes and moved into its package; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.common;

/**
 * The BCH (Bose-Chaudhuri-Hocquenghem) codes that protect a QR code's format and version
 * information: what the encoder writes, and what the decoder compares a symbol's bits with.
 *
 * @author satorux@google.com (Satoru Takabayashi) - creator
 * @author dswitkin@google.com (Daniel Switkin) - ported from C++
 */
public final class BchCode {

  // From Appendix C in JISX0510:2004 (p.65).
  private static final int FORMAT_INFO_POLY = 0x537;
  public static final int FORMAT_INFO_MASK = 0x5412;

  // From Appendix D in JISX0510:2004 (p. 67)
  private static final int VERSION_INFO_POLY = 0x1f25;  // 1 1111 0010 0101

  private BchCode() {
  }

  /**
   * The 15 format information bits, masked, for the 5 bits of an error correction level and a
   * mask pattern. See 8.9 of JISX0510:2004 (p.45).
   */
  public static int formatInfo(int levelAndMask) {
    return ((levelAndMask << 10) | calculateBCHCode(levelAndMask, FORMAT_INFO_POLY)) ^ FORMAT_INFO_MASK;
  }

  /** The 18 version information bits of a version from 7 to 40. See 8.10 of JISX0510:2004 (p.45). */
  public static int versionInfo(int versionNumber) {
    return (versionNumber << 12) | calculateBCHCode(versionNumber, VERSION_INFO_POLY);
  }

  // Calculate BCH code for "value" using polynomial "poly".
  // Example: Calculation of version information of 7.
  // f(x) is created from 7.
  //   - 7 = 000111 in 6 bits
  //   - f(x) = x^2 + x^1 + x^0
  // g(x) is given by the standard (p. 67)
  //   - g(x) = x^12 + x^11 + x^10 + x^9 + x^8 + x^5 + x^2 + 1
  // Multiply f(x) by x^(18 - 6)
  //   - f'(x) = f(x) * x^(18 - 6)
  //   - f'(x) = x^14 + x^13 + x^12
  // Calculate the remainder of f'(x) / g(x)
  //         x^2
  //         __________________________________________________
  //   g(x) )x^14 + x^13 + x^12
  //         x^14 + x^13 + x^12 + x^11 + x^10 + x^7 + x^4 + x^2
  //         --------------------------------------------------
  //                              x^11 + x^10 + x^7 + x^4 + x^2
  //
  // The remainder is x^11 + x^10 + x^7 + x^4 + x^2
  // Encode it in binary: 110010010100
  // The return value is 0xc94 (1100 1001 0100)
  //
  // Since all coefficients in the polynomials are 1 or 0, we can do the calculation by bit
  // operations. We don't care if coefficients are positive or negative.
  public static int calculateBCHCode(int value, int poly) {
    if (poly == 0) {
      throw new IllegalArgumentException("0 polynomial");
    }
    // If poly is "1 1111 0010 0101" (version info poly), msbSetInPoly is 13. We'll subtract 1
    // from 13 to make it 12.
    int msbSetInPoly = findMSBSet(poly);
    value <<= msbSetInPoly - 1;
    // Do the division business using exclusive-or operations.
    while (findMSBSet(value) >= msbSetInPoly) {
      value ^= poly << (findMSBSet(value) - msbSetInPoly);
    }
    // Now the "value" is the remainder (i.e. the BCH code)
    return value;
  }

  // The position of the most significant bit set in "value", from 1 to 32, or 0 if none is.
  private static int findMSBSet(int value) {
    return 32 - Integer.numberOfLeadingZeros(value);
  }

}
