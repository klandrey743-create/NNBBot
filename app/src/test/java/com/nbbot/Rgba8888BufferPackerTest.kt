package com.nbbot

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Rgba8888BufferPackerTest {
    @Test fun packsRowsWithoutAssumingPaddingAfterTheLastRow() {
        // Two RGBA pixels per row. The first row has four padding bytes;
        // the final row ends immediately after its last pixel.
        val source = byteArrayOf(
            1, 2, 3, 4, 5, 6, 7, 8, 90, 91, 92, 93,
            9, 10, 11, 12, 13, 14, 15, 16
        )

        val packed = Rgba8888BufferPacker.pack(
            ByteBuffer.wrap(source), width = 2, height = 2, rowStride = 12, pixelStride = 4
        )

        assertArrayEquals(
            byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16),
            packed ?: throw AssertionError("expected packed pixel bytes")
        )
    }

    @Test fun respectsBufferPositionAndLimit() {
        val source = ByteBuffer.wrap(byteArrayOf(99, 1, 2, 3, 4, 5, 6, 7, 8, 88))
        source.position(1)
        source.limit(9)

        val packed = Rgba8888BufferPacker.pack(
            source, width = 2, height = 1, rowStride = 8, pixelStride = 4
        )

        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), packed ?: throw AssertionError("expected packed pixel bytes"))
    }

    @Test fun rejectsBufferTruncatedBeforeLastPixel() {
        val truncated = ByteBuffer.wrap(ByteArray(15))

        assertNull(
            Rgba8888BufferPacker.pack(
                truncated, width = 2, height = 2, rowStride = 12, pixelStride = 4
            )
        )
    }

    @Test fun rejectsPackedOutputSizeOverflow() {
        val source = ByteBuffer.allocate(0)

        assertNull(
            Rgba8888BufferPacker.pack(
                source, width = 1, height = Int.MAX_VALUE, rowStride = 4, pixelStride = 4
            )
        )
    }

    @Test fun rejectsInvalidDimensionsAndStrides() {
        val source = ByteBuffer.wrap(ByteArray(64))

        assertNull(Rgba8888BufferPacker.pack(source, 0, 2, 8, 4))
        assertNull(Rgba8888BufferPacker.pack(source, 2, 2, 7, 4))
        assertNull(Rgba8888BufferPacker.pack(source, 2, 2, 8, 3))
    }
}
