package at.esoren.vystormcontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ChunkAreaTest {
    @Test
    void givenOneBlock_whenCounted_thenOneChunk() {
        assertEquals(1, ChunkArea.count(5, 5, 5, 5));
    }

    @Test
    void givenCornersAcrossZero_whenCounted_thenNegativeChunksCountToo() {
        assertEquals(4, ChunkArea.count(-1, -1, 0, 0));
    }

    @Test
    void givenCornersInEitherOrder_whenCounted_thenTheCountIsTheSame() {
        assertEquals(ChunkArea.count(0, 0, 47, 31), ChunkArea.count(47, 31, 0, 0));
        assertEquals(6, ChunkArea.count(0, 0, 47, 31));
    }
}
