// Copyright 2007 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed and moved; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel;
import io.github.yojen7.permafrost.core.qr.zxing.common.Version;

/**
 * <p>Encapsulates a block of data within a QR Code. QR Codes may split their data into
 * multiple blocks, each of which is a unit of data and error-correction codewords. Each
 * is represented by an instance of this class.</p>
 *
 * @author Sean Owen
 */
record DataBlock(int numDataCodewords, byte[] codewords) {

  /**
   * The data of a QR code with several blocks is interleaved: the first byte of each block, then
   * the second, and so on. This separates it into the original blocks.
   */
  static DataBlock[] getDataBlocks(byte[] rawCodewords,
                                   Version version,
                                   ErrorCorrectionLevel ecLevel) {

    if (rawCodewords.length != version.getTotalCodewords()) {
      throw new IllegalArgumentException();
    }

    Version.ECBlocks ecBlocks = version.getECBlocksForLevel(ecLevel);

    int totalBlocks = 0;
    Version.ECB[] ecBlockArray = ecBlocks.ecBlocks();
    for (Version.ECB ecBlock : ecBlockArray) {
      totalBlocks += ecBlock.count();
    }

    DataBlock[] result = new DataBlock[totalBlocks];
    int numResultBlocks = 0;
    for (Version.ECB ecBlock : ecBlockArray) {
      for (int i = 0; i < ecBlock.count(); i++) {
        int numDataCodewords = ecBlock.dataCodewords();
        int numBlockCodewords = ecBlocks.ecCodewordsPerBlock() + numDataCodewords;
        result[numResultBlocks++] = new DataBlock(numDataCodewords, new byte[numBlockCodewords]);
      }
    }

    // All blocks have the same amount of data, except that the last n
    // (where n may be 0) have 1 more byte. Figure out where these start.
    int shorterBlocksTotalCodewords = result[0].codewords.length;
    int longerBlocksStartAt = result.length - 1;
    while (longerBlocksStartAt >= 0) {
      int numCodewords = result[longerBlocksStartAt].codewords.length;
      if (numCodewords == shorterBlocksTotalCodewords) {
        break;
      }
      longerBlocksStartAt--;
    }
    longerBlocksStartAt++;

    int shorterBlocksNumDataCodewords = shorterBlocksTotalCodewords - ecBlocks.ecCodewordsPerBlock();
    // The last elements of result may be 1 element longer;
    // first fill out as many elements as all of them have
    int rawCodewordsOffset = 0;
    for (int i = 0; i < shorterBlocksNumDataCodewords; i++) {
      for (int j = 0; j < numResultBlocks; j++) {
        result[j].codewords[i] = rawCodewords[rawCodewordsOffset++];
      }
    }
    for (int j = longerBlocksStartAt; j < numResultBlocks; j++) {
      result[j].codewords[shorterBlocksNumDataCodewords] = rawCodewords[rawCodewordsOffset++];
    }
    int max = result[0].codewords.length;
    for (int i = shorterBlocksNumDataCodewords; i < max; i++) {
      for (int j = 0; j < numResultBlocks; j++) {
        int iOffset = j < longerBlocksStartAt ? i : i + 1;
        result[j].codewords[iOffset] = rawCodewords[rawCodewordsOffset++];
      }
    }
    return result;
  }

}
