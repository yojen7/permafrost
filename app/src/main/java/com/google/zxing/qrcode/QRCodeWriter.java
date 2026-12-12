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
// reads and writes; see NOTICE.

package com.google.zxing.qrcode;

import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.QRCode;

/**
 * This object renders a QR Code as a BitMatrix 2D array of greyscale values.
 *
 * @author dswitkin@google.com (Daniel Switkin)
 */
public final class QRCodeWriter {

  /**
   * @param contents text to encode
   * @param width desired width (in pixel units)
   * @param height desired height (in pixel units)
   * @param errorCorrectionLevel error correction level to use
   * @param quietZone the size of the QR quiet zone (in modules)
   */
  public BitMatrix encode(String contents,
                          int width,
                          int height,
                          ErrorCorrectionLevel errorCorrectionLevel,
                          int quietZone) throws WriterException {

    if (contents.isEmpty()) {
      throw new IllegalArgumentException("Found empty contents");
    }

    if (width < 0 || height < 0) {
      throw new IllegalArgumentException("Requested dimensions are too small: " + width + 'x' +
          height);
    }

    QRCode code = Encoder.encode(contents, errorCorrectionLevel);
    return renderResult(code, width, height, quietZone);
  }

  /**
   * Renders the given {@link QRCode} as a {@link BitMatrix}, scaling the
   * same to be compliant with the provided dimensions.
   *
   * <p>If no scaling is required, both {@code width} and {@code height}
   * arguments should be non-positive numbers.
   *
   * @param code {@code QRCode} to be adapted as a {@code BitMatrix}
   * @param width desired width for the {@code QRCode} (in pixel units)
   * @param height desired height for the {@code QRCode} (in pixel units)
   * @param quietZone the size of the QR quiet zone (in pixel units)
   * @return {@code BitMatrix} instance
   *
   * @throws IllegalStateException if {@code code} does not have
   *      a {@link QRCode#getMatrix() Matrix}
   *
   * @throws NullPointerException if {@code code} is {@code null}
   */
  public static BitMatrix renderResult(QRCode code, int width, int height, int quietZone) {
    // Note that the input matrix uses 0 == white, 1 == black, while the output matrix uses
    // 0 == black, 255 == white (i.e. an 8 bit greyscale bitmap).
    ByteMatrix input = code.getMatrix();
    if (input == null) {
      throw new IllegalStateException();
    }
    int inputWidth = input.getWidth();
    int inputHeight = input.getHeight();
    int qrWidth = inputWidth + (quietZone * 2);
    int qrHeight = inputHeight + (quietZone * 2);
    int outputWidth = Math.max(width, qrWidth);
    int outputHeight = Math.max(height, qrHeight);

    int multiple = Math.min(outputWidth / qrWidth, outputHeight / qrHeight);
    // Padding includes both the quiet zone and the extra white pixels to accommodate the requested
    // dimensions. For example, if input is 25x25 the QR will be 33x33 including the quiet zone.
    // If the requested size is 200x160, the multiple will be 4, for a QR of 132x132. These will
    // handle all the padding from 100x100 (the actual QR) up to 200x160.
    int leftPadding = (outputWidth - (inputWidth * multiple)) / 2;
    int topPadding = (outputHeight - (inputHeight * multiple)) / 2;

    BitMatrix output = new BitMatrix(outputWidth, outputHeight);

    for (int inputY = 0, outputY = topPadding; inputY < inputHeight; inputY++, outputY += multiple) {
      // Write the contents of this row of the barcode
      for (int inputX = 0, outputX = leftPadding; inputX < inputWidth; inputX++, outputX += multiple) {
        if (input.get(inputX, inputY) == 1) {
          output.setRegion(outputX, outputY, multiple, multiple);
        }
      }
    }

    return output;
  }
}
