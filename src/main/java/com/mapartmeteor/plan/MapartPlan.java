package com.mapartmeteor.plan;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.state.property.Properties;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every block of the map, sorted in build order (strips along Z, going back and forth), plus what is already built.
 */
public final class MapartPlan {
    /** Blocks re-checked per tick, so that rejected or broken blocks far from the player are noticed too. */
    private static final int SWEEP_PER_TICK = 8192;

    private final BlockPos[] positions;
    private final BlockState[] states;
    private final Long2IntOpenHashMap index;
    private final BitSet done;
    private final boolean dirtAsGrass, matchAxis;
    private final int skipped;
    private int sweep;

    /** Blocks of each (x, z) column and how many of them are missing, to quickly look around a position. */
    private final int minX, minZ, sizeX, sizeZ;
    private final int[][] columns;
    private final int[] columnMissing;

    private MapartPlan(BlockPos[] positions, BlockState[] states, int skipped, boolean dirtAsGrass, boolean matchAxis) {
        this.positions = positions;
        this.states = states;
        this.skipped = skipped;
        this.dirtAsGrass = dirtAsGrass;
        this.matchAxis = matchAxis;
        this.done = new BitSet(positions.length);
        this.index = new Long2IntOpenHashMap(positions.length);
        this.index.defaultReturnValue(-1);
        for (int i = 0; i < positions.length; i++) index.put(positions[i].asLong(), i);

        int x0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z0 = Integer.MAX_VALUE, z1 = Integer.MIN_VALUE;
        for (BlockPos pos : positions) {
            x0 = Math.min(x0, pos.getX());
            x1 = Math.max(x1, pos.getX());
            z0 = Math.min(z0, pos.getZ());
            z1 = Math.max(z1, pos.getZ());
        }
        this.minX = x0;
        this.minZ = z0;
        this.sizeX = positions.length == 0 ? 0 : x1 - x0 + 1;
        this.sizeZ = positions.length == 0 ? 0 : z1 - z0 + 1;
        this.columnMissing = new int[sizeX * sizeZ];
        for (BlockPos pos : positions) columnMissing[columnOf(pos.getX(), pos.getZ())]++;
        this.columns = new int[sizeX * sizeZ][];
        for (int c = 0; c < columns.length; c++) columns[c] = new int[columnMissing[c]];
        int[] filled = new int[columns.length];
        for (int i = 0; i < positions.length; i++) {
            int c = columnOf(positions[i].getX(), positions[i].getZ());
            columns[c][filled[c]++] = i;
        }
    }

    private int columnOf(int x, int z) {
        int dx = x - minX, dz = z - minZ;
        return dx < 0 || dz < 0 || dx >= sizeX || dz >= sizeZ ? -1 : dx * sizeZ + dz;
    }

    /** Whether a column is within the area of the map, or at most {@code margin} blocks away from it. */
    public boolean isInside(int x, int z, int margin) {
        return x >= minX - margin && z >= minZ - margin && x < minX + sizeX + margin && z < minZ + sizeZ + margin;
    }

    public boolean hasMissing(int x, int z) {
        int c = columnOf(x, z);
        return c != -1 && columnMissing[c] > 0;
    }

    /** Indices of all blocks in a column. Only valid where {@link #hasMissing} is true. */
    public int[] column(int x, int z) {
        return columns[columnOf(x, z)];
    }

    private void setDone(int i, boolean value) {
        if (done.get(i) == value) return;
        done.set(i, value);
        columnMissing[columnOf(positions[i].getX(), positions[i].getZ())] += value ? -1 : 1;
    }

    public static MapartPlan create(Long2ObjectOpenHashMap<BlockState> blocks, BlockPos start, int lineWidth, boolean dirtAsGrass, boolean matchAxis) {
        record Entry(BlockPos pos, BlockState state) {}

        List<Entry> entries = new ArrayList<>(blocks.size());
        int skipped = 0;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;

        for (Long2ObjectMap.Entry<BlockState> e : blocks.long2ObjectEntrySet()) {
            BlockState state = e.getValue();
            // Liquids and blocks without an item (fire, portals...) can't be placed from a block item.
            if (!state.getFluidState().isEmpty() || state.getBlock().asItem() == Items.AIR) {
                skipped++;
                continue;
            }
            BlockPos pos = BlockPos.fromLong(e.getLongKey());
            entries.add(new Entry(pos, state));
            minX = Math.min(minX, pos.getX());
            maxX = Math.max(maxX, pos.getX());
            minZ = Math.min(minZ, pos.getZ());
            maxZ = Math.max(maxZ, pos.getZ());
        }

        // Start from the corner closest to the player.
        boolean flipX = Math.abs(start.getX() - maxX) < Math.abs(start.getX() - minX);
        boolean flipZ = Math.abs(start.getZ() - maxZ) < Math.abs(start.getZ() - minZ);
        int x0 = minX, x1 = maxX;

        Comparator<Entry> order = Comparator
            .comparingInt((Entry e) -> strip(e.pos, x0, x1, flipX, lineWidth))
            .thenComparingInt(e -> (strip(e.pos, x0, x1, flipX, lineWidth) % 2 == 0) != flipZ ? e.pos.getZ() : -e.pos.getZ())
            .thenComparingInt(e -> e.pos.getY())
            .thenComparingInt(e -> flipX ? -e.pos.getX() : e.pos.getX());
        entries.sort(order);

        return new MapartPlan(
            entries.stream().map(Entry::pos).toArray(BlockPos[]::new),
            entries.stream().map(Entry::state).toArray(BlockState[]::new),
            skipped, dirtAsGrass, matchAxis
        );
    }

    private static int strip(BlockPos pos, int minX, int maxX, boolean flip, int width) {
        return (flip ? maxX - pos.getX() : pos.getX() - minX) / width;
    }

    public int size() {
        return positions.length;
    }

    public int doneCount() {
        return done.cardinality();
    }

    public int skipped() {
        return skipped;
    }

    public BlockPos pos(int i) {
        return positions[i];
    }

    public BlockState state(int i) {
        return states[i];
    }

    public Item item(int i) {
        Item item = states[i].getBlock().asItem();
        return dirtAsGrass && item == Items.GRASS_BLOCK ? Items.DIRT : item;
    }

    public int indexOf(long pos) {
        return index.get(pos);
    }

    public boolean isDone(int i) {
        return done.get(i);
    }

    /** First index >= from that still has to be built, or -1. */
    public int nextMissing(int from) {
        int i = done.nextClearBit(from);
        return i < positions.length ? i : -1;
    }

    /** Re-reads one block from the world. Blocks in unloaded chunks keep their last known status. */
    public void refresh(World world, int i) {
        if (isLoaded(world, positions[i])) setDone(i, matches(states[i], world.getBlockState(positions[i])));
    }

    public void refreshAll(World world) {
        for (int i = 0; i < positions.length; i++) refresh(world, i);
    }

    public void sweep(World world) {
        for (int n = Math.min(SWEEP_PER_TICK, positions.length); n > 0; n--) {
            if (sweep >= positions.length) sweep = 0;
            refresh(world, sweep++);
        }
    }

    /** Every item of the map, including the ones that are already finished. */
    public Set<Item> allItems() {
        Set<Item> items = new LinkedHashSet<>();
        for (int i = 0; i < positions.length; i++) items.add(item(i));
        return items;
    }

    public Map<Item, Integer> missingItems() {
        Map<Item, Integer> items = new LinkedHashMap<>();
        for (int i = nextMissing(0); i != -1; i = nextMissing(i + 1)) items.merge(item(i), 1, Integer::sum);
        return items;
    }

    private boolean matches(BlockState required, BlockState actual) {
        if (required.getBlock() != actual.getBlock()) {
            return dirtAsGrass && required.isOf(Blocks.GRASS_BLOCK) && actual.isOf(Blocks.DIRT);
        }
        // Logs show a different map color on the top and on the side.
        return !matchAxis || !required.contains(Properties.AXIS) || required.get(Properties.AXIS) == actual.get(Properties.AXIS);
    }

    public static boolean isLoaded(World world, BlockPos pos) {
        return world.getChunkManager().isChunkLoaded(ChunkSectionPos.getSectionCoord(pos.getX()), ChunkSectionPos.getSectionCoord(pos.getZ()));
    }
}
