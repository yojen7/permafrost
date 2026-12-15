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

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed with the code it tests and
// moved into Permafrost's package with it: byte segments are always ISO-8859-1 and ECI
// designators are skipped, so the Shift_JIS, CP437 and Hanzi cases now expect that, or a
// ReaderException; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import io.github.yojen7.permafrost.core.qr.zxing.common.Version;

import org.junit.Assert;
import org.junit.Test;

/**
 * Tests {@link DecodedBitStreamParser}.
 *
 * @author Sean Owen
 */
public final class DecodedBitStreamParserTestCase extends Assert {

  @Test
  public void testSimpleByteMode() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x04, 4); // Byte mode
    builder.write(0x03, 8); // 3 bytes
    builder.write(0xF1, 8);
    builder.write(0xF2, 8);
    builder.write(0xF3, 8);
    String result = DecodedBitStreamParser.decode(builder.toByteArray(),
        Version.getVersionForNumber(1));
    assertEquals("\u00f1\u00f2\u00f3", result);
  }

  @Test
  public void testByteModeIsNotGuessedAsSJIS() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x04, 4); // Byte mode
    builder.write(0x04, 8); // 4 bytes
    builder.write(0xA1, 8);
    builder.write(0xA2, 8);
    builder.write(0xA3, 8);
    builder.write(0xD0, 8);
    String result = DecodedBitStreamParser.decode(builder.toByteArray(),
        Version.getVersionForNumber(1));
    assertEquals("\u00a1\u00a2\u00a3\u00d0", result);
  }

  @Test
  public void testECIIsSkipped() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x07, 4); // ECI mode
    builder.write(0x02, 8); // ECI 2 = CP437 encoding
    builder.write(0x04, 4); // Byte mode
    builder.write(0x03, 8); // 3 bytes
    builder.write(0xA1, 8);
    builder.write(0xA2, 8);
    builder.write(0xA3, 8);
    String result = DecodedBitStreamParser.decode(builder.toByteArray(),
        Version.getVersionForNumber(1));
    assertEquals("\u00a1\u00a2\u00a3", result);
  }

  @Test(expected = ReaderException.class)
  public void testHanziIsNotRead() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x0D, 4); // Hanzi mode
    builder.write(0x01, 4); // Subset 1 = GB2312 encoding
    builder.write(0x01, 8); // 1 characters
    builder.write(0x03C1, 13);
    DecodedBitStreamParser.decode(builder.toByteArray(), Version.getVersionForNumber(1));
  }

  @Test(expected = ReaderException.class)
  public void testKanjiIsNotRead() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x08, 4); // Kanji mode
    builder.write(0x01, 8); // 1 character
    builder.write(0x0000, 13);
    DecodedBitStreamParser.decode(builder.toByteArray(), Version.getVersionForNumber(1));
  }

  @Test(expected = ReaderException.class)
  public void testFNC1IsNotRead() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x05, 4); // FNC1 in first position
    builder.write(0x02, 4); // Alphanumeric mode
    builder.write(0x01, 9); // 1 character
    builder.write(0x0A, 6); // 'A'
    DecodedBitStreamParser.decode(builder.toByteArray(), Version.getVersionForNumber(1));
  }

  @Test
  public void testAlphanumericAndNumeric() throws Exception {
    BitSourceBuilder builder = new BitSourceBuilder();
    builder.write(0x02, 4); // Alphanumeric mode
    builder.write(0x03, 9); // 3 characters
    builder.write(10 * 45 + 11, 11); // "AB"
    builder.write(36, 6); // ' '
    builder.write(0x01, 4); // Numeric mode
    builder.write(0x04, 10); // 4 digits
    builder.write(123, 10); // "123"
    builder.write(4, 4); // "4"
    String result = DecodedBitStreamParser.decode(builder.toByteArray(),
        Version.getVersionForNumber(1));
    assertEquals("AB 1234", result);
  }

}
