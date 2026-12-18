// Copyright 2007 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed to the QR code Permafrost
// reads and writes and moved into its package; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

/**
 * <p>Encapsulates information about finder patterns in an image, including the location of
 * the three finder patterns, and their estimated module size.</p>
 *
 * @author Sean Owen
 */
record FinderPatternInfo(FinderPattern bottomLeft, FinderPattern topLeft, FinderPattern topRight) {
}
