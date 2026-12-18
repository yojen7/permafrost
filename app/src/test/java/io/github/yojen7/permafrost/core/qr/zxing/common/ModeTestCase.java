// Copyright 2008 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed with the code it tests and
// moved into Permafrost's package with it; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.common;

import org.junit.Assert;
import org.junit.Test;

/**
 * @author Sean Owen
 */
public final class ModeTestCase extends Assert {

  @Test
  public void testForBits() {
    assertSame(Mode.TERMINATOR, Mode.forBits(0x00));
    assertSame(Mode.NUMERIC, Mode.forBits(0x01));
    assertSame(Mode.ALPHANUMERIC, Mode.forBits(0x02));
    assertSame(Mode.BYTE, Mode.forBits(0x04));
    assertSame(Mode.ECI, Mode.forBits(0x07));
  }

  // Changed for Permafrost (yojen7, 2026): only the modes of ASCII payloads remain
  @Test(expected = IllegalArgumentException.class)
  public void testKanjiIsNotAMode() {
    Mode.forBits(0x08);
  }

  @Test(expected = IllegalArgumentException.class)
  public void testBadMode() {
    Mode.forBits(0x10);
  }

  @Test
  public void testCharacterCount() {
    // Spot check a few values
    assertEquals(10, Mode.NUMERIC.getCharacterCountBits(Version.getVersionForNumber(5)));
    assertEquals(12, Mode.NUMERIC.getCharacterCountBits(Version.getVersionForNumber(26)));
    assertEquals(14, Mode.NUMERIC.getCharacterCountBits(Version.getVersionForNumber(40)));
    assertEquals(9, Mode.ALPHANUMERIC.getCharacterCountBits(Version.getVersionForNumber(6)));
    assertEquals(8, Mode.BYTE.getCharacterCountBits(Version.getVersionForNumber(7)));
  }

}
