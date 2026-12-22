package com.mapartmeteor.modules;

import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.util.math.BlockPos;

/**
 * A place to get blocks from.
 *
 * @param item   the only item taken here, or null for anything the map needs
 * @param ground pick the items up from the floor (a duper dropping them) instead of opening a container
 */
public record Station(BlockPos pos, Item item, boolean ground) {
    public String label() {
        return (item == null ? "Qualquer bloco" : item.getName().getString()) + (ground ? " (chão)" : " (baú)");
    }

    /** Color of the block on a map, to tell the stations apart. */
    public int color() {
        return item instanceof BlockItem block ? block.getBlock().getDefaultMapColor().color : 0xFFAA3C;
    }
}
