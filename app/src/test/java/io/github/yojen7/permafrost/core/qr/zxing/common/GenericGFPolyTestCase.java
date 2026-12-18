// Copyright 2018 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed with the code it tests and
// moved into Permafrost's package with it; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.common;

import org.junit.Assert;
import org.junit.Test;

/**
 * Tests {@link GenericGFPoly}.
 */
public final class GenericGFPolyTestCase extends Assert {

  private static final GenericGF FIELD = GenericGF.QR_CODE_FIELD_256;

  @Test
  public void testZero() {
    assertEquals(FIELD.getZero(),FIELD.buildMonomial(1, 0));
    assertEquals(FIELD.getZero(), FIELD.buildMonomial(1, 2).multiply(0));
  }

  @Test
  public void testEvaluate() {
    assertEquals(3, FIELD.buildMonomial(0, 3).evaluateAt(0));
  }

}
