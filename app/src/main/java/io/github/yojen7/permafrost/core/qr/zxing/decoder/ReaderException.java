/*
 * Copyright 2007 ZXing authors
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
// reads and writes and moved into its package; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

/**
 * Thrown when no QR code can be read: none found, its format or version information unreadable,
 * or its errors beyond correction. One instance, without a stack trace, since a camera frame
 * without a readable code is the common case.
 *
 * @author Sean Owen
 */
final class ReaderException extends Exception {

  static final ReaderException INSTANCE = new ReaderException();

  private ReaderException() {
    super(null, null, false, false);
  }

}
