// Copyright 2007 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, moved into Permafrost's package with
// the code it tests; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import org.junit.Assert;
import org.junit.Test;

/**
 * @author Sean Owen
 */
public final class DataMaskTestCase extends Assert {

  @Test
  public void testMask0() {
    testMaskAcrossDimensions(0, (i, j) -> (i + j) % 2 == 0);
  }

  @Test
  public void testMask1() {
    testMaskAcrossDimensions(1, (i, j) -> i % 2 == 0);
  }

  @Test
  public void testMask2() {
    testMaskAcrossDimensions(2, (i, j) -> j % 3 == 0);
  }

  @Test
  public void testMask3() {
    testMaskAcrossDimensions(3, (i, j) -> (i + j) % 3 == 0);
  }

  @Test
  public void testMask4() {
    testMaskAcrossDimensions(4, (i, j) -> (i / 2 + j / 3) % 2 == 0);
  }

  @Test
  public void testMask5() {
    testMaskAcrossDimensions(5, (i, j) -> (i * j) % 2 + (i * j) % 3 == 0);
  }

  @Test
  public void testMask6() {
    testMaskAcrossDimensions(6, (i, j) -> ((i * j) % 2 + (i * j) % 3) % 2 == 0);
  }

  @Test
  public void testMask7() {
    testMaskAcrossDimensions(7, (i, j) -> ((i + j) % 2 + (i * j) % 3) % 2 == 0);
  }

  private static void testMaskAcrossDimensions(int reference, MaskCondition condition) {
    DataMask mask = DataMask.values()[reference];
    for (int version = 1; version <= 40; version++) {
      int dimension = 17 + 4 * version;
      testMask(mask, dimension, condition);
    }
  }

  private static void testMask(DataMask mask, int dimension, MaskCondition condition) {
    BitMatrix bits = new BitMatrix(dimension);
    mask.unmaskBitMatrix(bits, dimension);
    for (int i = 0; i < dimension; i++) {
      for (int j = 0; j < dimension; j++) {
        assertEquals(
            "(" + i + ',' + j + ')',
            condition.isMasked(i, j),
            bits.get(j, i));
      }
    }
  }

  @FunctionalInterface
  private interface MaskCondition {
    boolean isMasked(int i, int j);
  }

}
