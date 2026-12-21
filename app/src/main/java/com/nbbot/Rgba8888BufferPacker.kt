package com.nbbot

import java.nio.ByteBuffer

/**
 * Packs an ImageReader RGBA_8888 plane into tightly packed rows.
 *
 * Image.Plane buffers are only guaranteed to contain bytes through the last
 * pixel of the last row; padding after that row must not be assumed.
 */
internal object Rgba8888BufferPacker {
    private const val BYTES_PER_PIXEL = 4

    fun pack(
        buffer: ByteBuffer,
        width: Int,
        height: Int,
        rowStride: Int,
        pixelStride: Int
    ): ByteArray? {
        if (width <= 0 || height <= 0 || pixelStride != BYTES_PER_PIXEL) return null

        val rowBytesLong = width.toLong() * BYTES_PER_PIXEL
        val packedBytesLong = rowBytesLong * height.toLong()
        val requiredSourceBytes = (height - 1L) * rowStride.toLong() + rowBytesLong
        if (rowStride.toLong() < rowBytesLong ||
            rowBytesLong > Int.MAX_VALUE ||
            packedBytesLong > Int.MAX_VALUE ||
            requiredSourceBytes < 0L ||
            requiredSourceBytes > buffer.remaining().toLong()
        ) {
            return null
        }

        val rowBytes = rowBytesLong.toInt()
        val packed = ByteArray(packedBytesLong.toInt())
        val source = buffer.slice()
        for (row in 0 until height) {
            val sourceOffset = row.toLong() * rowStride.toLong()
            if (sourceOffset > Int.MAX_VALUE) return null
            source.position(sourceOffset.toInt())
            source.get(packed, row * rowBytes, rowBytes)
        }
        return packed
    }
}
