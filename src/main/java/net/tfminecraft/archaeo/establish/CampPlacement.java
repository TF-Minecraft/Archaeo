package net.tfminecraft.archaeo.establish;

import org.bukkit.block.data.BlockData;

import java.util.List;
import java.util.Locale;

/**
 * Client-only camp ghost plus a short reason the player can act on.
 *
 * @param allowed whether confirming would succeed
 * @param issue rule that failed, or {@code null} when allowed
 * @param ghosts blocks to send to this player only
 * @param originX template origin X (look-at, after clamp)
 * @param originY template origin Y
 * @param originZ template origin Z
 */
public record CampPlacement(
        boolean allowed,
        Issue issue,
        List<Ghost> ghosts,
        int originX,
        int originY,
        int originZ
) {
    /**
     * One preview cell. {@code fitting} false means tint with the invalid material.
     *
     * @param x block X
     * @param y block Y
     * @param z block Z
     * @param data client-only block
     * @param fitting whether this cell is clear and supported
     */
    public record Ghost(int x, int y, int z, BlockData data, boolean fitting) {
    }

    /**
     * Chunk or terrain rule that failed, in priority order for the boss bar.
     */
    public enum Issue {
        /** Crosshair did not hit a block. */
        LOOK_MISS,
        /** Aimed chunk is the archaeological dig. */
        ON_DIG,
        /** Ruin or camp already registered here. */
        OCCUPIED,
        /** Not a side-adjacent neighbor of the confirmed ruin. */
        NOT_NEIGHBOR,
        /** A template cell is not free. */
        BLOCKED,
        /** Ground under a floor piece is water or lava. */
        FLUID,
        /** Floor piece would float. */
        UNSUPPORTED;

        /**
         * @return message that says what to do about it
         */
        String key() {
            return "camp.refused." + name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }
}
