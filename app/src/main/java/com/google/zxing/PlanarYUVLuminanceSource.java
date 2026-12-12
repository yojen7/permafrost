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

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed to the QR code Permafrost
// reads and writes; see NOTICE.

package com.google.zxing;

/**
 * This object extends LuminanceSource around an array of YUV data returned from the camera driver:
 * its Y plane, width by height, one byte per position.
 *
 * It works for any pixel format where the Y channel is planar and appears first, including
 * YCbCr_420_SP and YCbCr_422_SP.
 *
 * @author dswitkin@google.com (Daniel Switkin)
 */
public final class PlanarYUVLuminanceSource extends LuminanceSource {

  private final byte[] yuvData;

  public PlanarYUVLuminanceSource(byte[] yuvData, int width, int height) {
    super(width, height);

    if (width * height > yuvData.length) {
      throw new IllegalArgumentException("Crop rectangle does not fit within image data.");
    }

    this.yuvData = yuvData;
  }

  @Override
  public byte[] getMatrix() {
    // The whole underlying image: no copy. The docs specifically warn that result.length must be
    // ignored.
    return yuvData;
  }

}
