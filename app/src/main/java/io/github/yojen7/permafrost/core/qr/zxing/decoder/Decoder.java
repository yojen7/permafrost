// Copyright 2007 ZXing authors
// SPDX-License-Identifier: Apache-2.0

// Changed for Permafrost (yojen7, 2026): from ZXing 3.5.4, trimmed and moved; see NOTICE.

package io.github.yojen7.permafrost.core.qr.zxing.decoder;

import io.github.yojen7.permafrost.core.qr.zxing.common.ErrorCorrectionLevel;
import io.github.yojen7.permafrost.core.qr.zxing.common.Version;
import io.github.yojen7.permafrost.core.qr.zxing.common.GenericGF;

/**
 * <p>The main class which implements QR Code decoding -- as opposed to locating and extracting
 * the QR Code from an image.</p>
 *
 * @author Sean Owen
 */
final class Decoder {

  private static final ReedSolomonDecoder rsDecoder = new ReedSolomonDecoder(GenericGF.QR_CODE_FIELD_256);

  private Decoder() {
  }

  /**
   * <p>Decodes a QR Code represented as a {@link BitMatrix}. A 1 or "true" is taken to mean a black module.</p>
   *
   * @throws ReaderException if the QR Code cannot be decoded, or error correction fails
   */
  static String decode(BitMatrix bits) throws ReaderException {

    BitMatrixParser parser = new BitMatrixParser(bits);
    try {
      return decode(parser);
    } catch (ReaderException e) {
      // Try a mirrored reading below
    }

    parser.remask();

    // Will be attempting a mirrored reading of the version and format info.
    parser.setMirror(true);

    parser.readVersion();

    parser.readFormatInformation();

    /*
     * Since we're here, this means we have successfully detected some kind
     * of version and format information when mirrored. This is a good sign,
     * that the QR code may be mirrored, and we should try once more with a
     * mirrored content.
     */
    parser.mirror();

    return decode(parser);
  }

  private static String decode(BitMatrixParser parser) throws ReaderException {
    Version version = parser.readVersion();
    ErrorCorrectionLevel ecLevel = parser.readFormatInformation().getErrorCorrectionLevel();

    byte[] codewords = parser.readCodewords();
    DataBlock[] dataBlocks = DataBlock.getDataBlocks(codewords, version, ecLevel);

    int totalBytes = 0;
    for (DataBlock dataBlock : dataBlocks) {
      totalBytes += dataBlock.numDataCodewords();
    }
    byte[] resultBytes = new byte[totalBytes];
    int resultOffset = 0;

    for (DataBlock dataBlock : dataBlocks) {
      byte[] codewordBytes = dataBlock.codewords();
      int numDataCodewords = dataBlock.numDataCodewords();
      correctErrors(codewordBytes, numDataCodewords);
      for (int i = 0; i < numDataCodewords; i++) {
        resultBytes[resultOffset++] = codewordBytes[i];
      }
    }

    return DecodedBitStreamParser.decode(resultBytes, version);
  }

  /**
   * <p>Given data and error-correction codewords received, possibly corrupted by errors, attempts to
   * correct the errors in-place using Reed-Solomon error correction.</p>
   */
  private static void correctErrors(byte[] codewordBytes, int numDataCodewords) throws ReaderException {
    int numCodewords = codewordBytes.length;
    int[] codewordsInts = new int[numCodewords];
    for (int i = 0; i < numCodewords; i++) {
      codewordsInts[i] = codewordBytes[i] & 0xFF;
    }
    rsDecoder.decode(codewordsInts, codewordBytes.length - numDataCodewords);
    // Copy back into array of bytes -- only need to worry about the bytes that were data
    // We don't care about errors in the error-correction codewords
    for (int i = 0; i < numDataCodewords; i++) {
      codewordBytes[i] = (byte) codewordsInts[i];
    }
  }

}
