// Copyright 2014 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed with the code it tests and
// moved into Permafrost's package with it; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import org.junit.Assert;
import org.junit.Test;

/**
 * Tests {@link MathUtils}.
 */
public final class MathUtilsTestCase extends Assert {

  private static final float EPSILON = 1.0E-8f;

  @Test
  public void testRound() {
    assertEquals(-1, MathUtils.round(-1.0f));
    assertEquals(0, MathUtils.round(0.0f));
    assertEquals(1, MathUtils.round(1.0f));

    assertEquals(2, MathUtils.round(1.9f));
    assertEquals(2, MathUtils.round(2.1f));

    assertEquals(3, MathUtils.round(2.5f));

    assertEquals(-2, MathUtils.round(-1.9f));
    assertEquals(-2, MathUtils.round(-2.1f));

    assertEquals(-3, MathUtils.round(-2.5f)); // This differs from Math.round()

    assertEquals(Integer.MAX_VALUE, MathUtils.round(Integer.MAX_VALUE));
    assertEquals(Integer.MIN_VALUE, MathUtils.round(Integer.MIN_VALUE));

    assertEquals(Integer.MAX_VALUE, MathUtils.round(Float.POSITIVE_INFINITY));
    assertEquals(Integer.MIN_VALUE, MathUtils.round(Float.NEGATIVE_INFINITY));

    assertEquals(0, MathUtils.round(Float.NaN));
  }

  @Test
  public void testDistance() {
    assertEquals((float) Math.sqrt(8.0), MathUtils.distance(1.0f, 2.0f, 3.0f, 4.0f), EPSILON);
    assertEquals(0.0f, MathUtils.distance(1.0f, 2.0f, 1.0f, 2.0f), EPSILON);

    assertEquals((float) Math.sqrt(8.0), MathUtils.distance(1, 2, 3, 4), EPSILON);
    assertEquals(0.0f, MathUtils.distance(1, 2, 1, 2), EPSILON);
  }

}
