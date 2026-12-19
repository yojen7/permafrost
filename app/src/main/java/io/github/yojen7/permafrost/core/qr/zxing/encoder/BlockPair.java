// Copyright 2008 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed and moved; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.encoder;

record BlockPair(byte[] dataBytes, byte[] errorCorrectionBytes) {
}
