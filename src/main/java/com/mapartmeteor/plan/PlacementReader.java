package com.mapartmeteor.plan;

import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.container.LitematicaBlockStateContainer;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.schematic.placement.SubRegionPlacement;
import fi.dy.masa.litematica.util.PositionUtils;
import fi.dy.masa.malilib.util.LayerRange;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3i;

/**
 * Copies a whole Litematica placement into world coordinates. Litematica's own schematic world only holds the chunks
 * around the player, which is not enough to plan a map that is bigger than the render distance.
 */
public final class PlacementReader {
    private PlacementReader() {
    }

    /** The selected placement, or the only enabled one when nothing is selected. */
    public static SchematicPlacement findPlacement() {
        var manager = DataManager.getSchematicPlacementManager();
        SchematicPlacement selected = manager.getSelectedSchematicPlacement();
        if (selected != null) return selected.isEnabled() ? selected : null;

        SchematicPlacement only = null;
        for (SchematicPlacement placement : manager.getAllSchematicsPlacements()) {
            if (!placement.isEnabled()) continue;
            if (only != null) return null;
            only = placement;
        }
        return only;
    }

    public static Long2ObjectOpenHashMap<BlockState> read(SchematicPlacement placement, boolean respectLayers) {
        Long2ObjectOpenHashMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
        LitematicaSchematic schematic = placement.getSchematic();
        LayerRange layers = DataManager.getRenderLayerRange();

        for (var entry : placement.getEnabledRelativeSubRegionPlacements().entrySet()) {
            SubRegionPlacement region = entry.getValue();
            LitematicaBlockStateContainer container = schematic.getSubRegionContainer(entry.getKey());
            BlockPos areaSize = schematic.getAreaSize(entry.getKey());
            if (container == null || areaSize == null) continue;

            BlockMirror mainMirror = placement.getMirror();
            BlockMirror subMirror = region.getMirror();
            BlockRotation mainRotation = placement.getRotation();
            BlockRotation rotation = mainRotation.rotate(region.getRotation());

            // The main rotation is applied after the sub region mirror, so a quarter turn swaps its axis.
            if (subMirror != BlockMirror.NONE
                && (mainRotation == BlockRotation.CLOCKWISE_90 || mainRotation == BlockRotation.COUNTERCLOCKWISE_90)) {
                subMirror = subMirror == BlockMirror.FRONT_BACK ? BlockMirror.LEFT_RIGHT : BlockMirror.FRONT_BACK;
            }

            BlockPos base = PositionUtils.getTransformedBlockPos(region.getPos(), mainMirror, mainRotation).add(placement.getOrigin());

            // Regions selected "backwards" have negative sizes; the container always starts at the minimum corner.
            int minX = Math.min(0, areaSize.getX() + 1);
            int minY = Math.min(0, areaSize.getY() + 1);
            int minZ = Math.min(0, areaSize.getZ() + 1);

            Vec3i size = container.getSize();
            for (int y = 0; y < size.getY(); y++) {
                for (int z = 0; z < size.getZ(); z++) {
                    for (int x = 0; x < size.getX(); x++) {
                        BlockState state = container.get(x, y, z);
                        if (state.isAir() || state.isOf(Blocks.STRUCTURE_VOID)) continue;

                        BlockPos pos = PositionUtils.getTransformedPlacementPosition(
                            new BlockPos(x + minX, y + minY, z + minZ), placement, region).add(base);
                        if (respectLayers && !layers.isPositionWithinRange(pos)) continue;

                        if (mainMirror != BlockMirror.NONE) state = state.mirror(mainMirror);
                        if (subMirror != BlockMirror.NONE) state = state.mirror(subMirror);
                        if (rotation != BlockRotation.NONE) state = state.rotate(rotation);

                        blocks.put(pos.asLong(), state);
                    }
                }
            }
        }

        return blocks;
    }
}
