package dev.parkwalkers;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

/** Cheap "can a person stand here" queries. Never loads chunks: unloaded = blocked. */
final class Terrain {
    private Terrain() {}

    /** Max step up (blocks). Full blocks / kerbs are fine, walls and fences are not. */
    private static final double STEP_UP = 1.0001;
    /** Max drop (blocks) before a ledge counts as blocked. */
    private static final double DROP = 2.0;

    /**
     * @return the standing height at (x,z) reachable from refY, or NaN if the spot is blocked
     *         (wall, ledge, water, low ceiling, unloaded chunk).
     */
    static double ground(World w, double x, double z, double refY) {
        int bx = M.floor(x), bz = M.floor(z);
        int top = M.floor(refY + 1.1);
        int bottom = M.floor(refY - DROP);
        if (!w.isChunkLoaded(bx >> 4, bz >> 4)) return Double.NaN;

        for (int by = top; by >= bottom; by--) {
            Block b = w.getBlockAt(bx, by, bz);
            if (b.isPassable()) continue; // air, water, grass...: nothing to stand on

            double stand = by + topOf(b);
            if (stand - refY > STEP_UP) return Double.NaN;

            // headroom: two cells above the block must be passable and not fluid
            Block above = w.getBlockAt(bx, by + 1, bz);
            if (!above.isPassable() || above.isLiquid()) return Double.NaN;
            if (!w.getBlockAt(bx, by + 2, bz).isPassable()) return Double.NaN;
            return stand;
        }
        return Double.NaN;
    }

    /** Height of the block's collision shape (carpet 0.0625, slab 0.5, full block 1.0, fence 1.5). */
    private static double topOf(Block b) {
        double max = 0;
        for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) max = Math.max(max, bb.getMaxY());
        return max <= 0 ? 1.0 : max;
    }
}
