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

// Changed for Permafrost (yojen7, 2026): converted from ZXing 3.5.4's
// core/src/test/java/com/google/zxing/BufferedImageLuminanceSource.java to Kotlin, line for
// line, because this build compiles Java tests against android.jar, which has no java.awt. Then
// trimmed with LuminanceSource: getMatrix only.

package com.google.zxing

import java.awt.image.BufferedImage

/**
 * This LuminanceSource implementation is meant for J2SE clients and our blackbox unit tests.
 *
 * @author dswitkin@google.com (Daniel Switkin)
 * @author Sean Owen
 * @author code@elektrowolle.de (Wolfgang Jung)
 */
class BufferedImageLuminanceSource @JvmOverloads constructor(
    image: BufferedImage,
    private val left: Int = 0,
    private val top: Int = 0,
    width: Int = image.width,
    height: Int = image.height
) : LuminanceSource(width, height) {

    private val image: BufferedImage

    init {
        if (image.type == BufferedImage.TYPE_BYTE_GRAY) {
            this.image = image
        } else {
            val sourceWidth = image.width
            val sourceHeight = image.height
            if (left + width > sourceWidth || top + height > sourceHeight) {
                throw IllegalArgumentException("Crop rectangle does not fit within image data.")
            }

            this.image = BufferedImage(sourceWidth, sourceHeight, BufferedImage.TYPE_BYTE_GRAY)

            val raster = this.image.raster
            val buffer = IntArray(width)
            for (y in top until top + height) {
                image.getRGB(left, y, width, 1, buffer, 0, sourceWidth)
                for (x in 0 until width) {
                    val pixel = buffer[x]

                    // The color of fully-transparent pixels is irrelevant. They are often, technically, fully-transparent
                    // black (0 alpha, and then 0 RGB). They are often used, of course as the "white" area in a
                    // barcode image. Force any such pixel to be white:
                    if ((pixel.toLong() and 0xFF000000L) == 0L) {
                        // white, so we know its luminance is 255
                        buffer[x] = 0xFF
                    } else {
                        // .299R + 0.587G + 0.114B (YUV/YIQ for PAL and NTSC),
                        // (306*R) >> 10 is approximately equal to R*0.299, and so on.
                        // 0x200 >> 10 is 0.5, it implements rounding.
                        buffer[x] = (306 * ((pixel shr 16) and 0xFF) +
                            601 * ((pixel shr 8) and 0xFF) +
                            117 * (pixel and 0xFF) +
                            0x200) shr 10
                    }
                }
                raster.setPixels(left, y, width, 1, buffer)
            }
        }
    }

    override fun getMatrix(): ByteArray {
        val width = width
        val height = height
        val area = width * height
        val matrix = ByteArray(area)
        // The underlying raster of image consists of area bytes with the luminance values
        image.raster.getDataElements(left, top, width, height, matrix)
        return matrix
    }
}
