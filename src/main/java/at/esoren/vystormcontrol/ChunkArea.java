package at.esoren.vystormcontrol;

/** Chunk count of a block rectangle, for the forceload preview and its limit. Any thread (no state). */
final class ChunkArea {
    private ChunkArea() {}

    /** Number of chunks in the block rectangle from (x1, z1) to (x2, z2), corners included, in any order. */
    static long count(int x1, int z1, int x2, int z2) {
        long dx = Math.abs((long) Math.floorDiv(x2, 16) - Math.floorDiv(x1, 16)) + 1, dz = Math.abs((long) Math.floorDiv(z2, 16) - Math.floorDiv(z1, 16)) + 1;
        return dx * dz;
    }
}
