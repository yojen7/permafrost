// Copyright 2008 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed and moved; see NOTICE.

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
    while (findMSBSet(value) >= msbSetInPoly) {
      value ^= poly << (findMSBSet(value) - msbSetInPoly);
    }
    return value;
  }

  // The position of the most significant bit set in "value", from 1 to 32, or 0 if none is.
  private static int findMSBSet(int value) {
    return 32 - Integer.numberOfLeadingZeros(value);
  }

}
