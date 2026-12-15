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

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, read by the harness's one decoder
// (QrDecoder, in place of MultiFormatReader) without a try-harder pass, which went with the
// decode hints, and moved into Permafrost's package. The decoder reads ASCII only, so only the
// 21 images of ASCII text count: the required counts are ZXing's (32, 30, 31, 31) less the
// images of Japanese text that ZXing 3.5.4 decoded (14, 13, 13, 13). See NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

/**
 * @author Sean Owen
 */
public final class QRCodeBlackBox2TestCase extends AbstractBlackBoxTestCase {

  public QRCodeBlackBox2TestCase() {
    super("src/test/resources/blackbox/qrcode-2");
    addTest(18, 0.0f);
    addTest(17, 90.0f);
    addTest(18, 180.0f);
    addTest(18, 270.0f);
  }

}
