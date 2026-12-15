/*
 * Copyright 2009 ZXing authors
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
// decode hints, and moved into Permafrost's package; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

/**
 * Some very difficult exposure conditions including self-shadowing, which happens a lot when
 * pointing down at a barcode (i.e. the phone's shadow falls across part of the image).
 * The global histogram gets about 5/15, where the local one gets 15/15.
 *
 * @author dswitkin@google.com (Daniel Switkin)
 */
public final class QRCodeBlackBox5TestCase extends AbstractBlackBoxTestCase {

  public QRCodeBlackBox5TestCase() {
    super("src/test/resources/blackbox/qrcode-5");
    addTest(19, 0.0f);
    addTest(19, 90.0f);
    addTest(19, 180.0f);
    addTest(19, 270.0f);
  }

}
