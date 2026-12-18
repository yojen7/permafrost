// Copyright 2007 ZXing authors
// SPDX-License-Identifier: Apache-2.0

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
