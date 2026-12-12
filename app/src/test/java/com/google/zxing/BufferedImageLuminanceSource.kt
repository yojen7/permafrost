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
// line, because this build compiles Java tests against android.jar, which has no java.awt.

package com.google.zxing

import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import kotlin.math.max
import kotlin.math.min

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

    override fun getRow(y: Int, row: ByteArray?): ByteArray {
        if (y < 0 || y >= height) {
            throw IllegalArgumentException("Requested row is outside the image: $y")
        }
        val width = width
        val out = if (row == null || row.size < width) ByteArray(width) else row
        // The underlying raster of image consists of bytes with the luminance values
        image.raster.getDataElements(left, top + y, width, 1, out)
        return out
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

    override fun isCropSupported(): Boolean = true

    override fun crop(left: Int, top: Int, width: Int, height: Int): LuminanceSource =
        BufferedImageLuminanceSource(image, this.left + left, this.top + top, width, height)

    override fun isRotateSupported(): Boolean = true

    override fun rotateCounterClockwise(): LuminanceSource {
        val sourceWidth = image.width
        val sourceHeight = image.height

        // Rotate 90 degrees counterclockwise.
        val transform = AffineTransform(0.0, -1.0, 1.0, 0.0, 0.0, sourceWidth.toDouble())

        // Note width/height are flipped since we are rotating 90 degrees.
        val rotatedImage = BufferedImage(sourceHeight, sourceWidth, BufferedImage.TYPE_BYTE_GRAY)

        // Draw the original image into rotated, via transformation
        val g = rotatedImage.createGraphics()
        g.drawImage(image, transform, null)
        g.dispose()

        // Maintain the cropped region, but rotate it too.
        val width = width
        return BufferedImageLuminanceSource(rotatedImage, top, sourceWidth - (left + width), height, width)
    }

    override fun rotateCounterClockwise45(): LuminanceSource {
        val width = width
        val height = height

        val oldCenterX = left + width / 2
        val oldCenterY = top + height / 2

        // Rotate 45 degrees counterclockwise.
        val transform = AffineTransform.getRotateInstance(MINUS_45_IN_RADIANS, oldCenterX.toDouble(), oldCenterY.toDouble())

        val sourceDimension = max(image.width, image.height)
        val rotatedImage = BufferedImage(sourceDimension, sourceDimension, BufferedImage.TYPE_BYTE_GRAY)

        // Draw the original image into rotated, via transformation
        val g = rotatedImage.createGraphics()
        g.drawImage(image, transform, null)
        g.dispose()

        val halfDimension = max(width, height) / 2
        val newLeft = max(0, oldCenterX - halfDimension)
        val newTop = max(0, oldCenterY - halfDimension)
        val newRight = min(sourceDimension - 1, oldCenterX + halfDimension)
        val newBottom = min(sourceDimension - 1, oldCenterY + halfDimension)

        return BufferedImageLuminanceSource(rotatedImage, newLeft, newTop, newRight - newLeft, newBottom - newTop)
    }

    private companion object {
        const val MINUS_45_IN_RADIANS = -0.7853981633974483 // Math.toRadians(-45.0)
    }
}
