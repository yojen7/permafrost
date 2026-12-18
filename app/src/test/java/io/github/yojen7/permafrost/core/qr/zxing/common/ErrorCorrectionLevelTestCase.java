// Copyright 2008 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, moved into Permafrost's package with
// the code it tests; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.common;

import org.junit.Assert;
import org.junit.Test;

/**
 * @author Sean Owen
 */
public final class ErrorCorrectionLevelTestCase extends Assert {

  @Test
  public void testForBits() {
    assertSame(ErrorCorrectionLevel.M, ErrorCorrectionLevel.forBits(0));
    assertSame(ErrorCorrectionLevel.L, ErrorCorrectionLevel.forBits(1));
    assertSame(ErrorCorrectionLevel.H, ErrorCorrectionLevel.forBits(2));
    assertSame(ErrorCorrectionLevel.Q, ErrorCorrectionLevel.forBits(3));
  }

  @Test(expected = IllegalArgumentException.class)
  public void testBadECLevel() {
    ErrorCorrectionLevel.forBits(4);
  }

}
