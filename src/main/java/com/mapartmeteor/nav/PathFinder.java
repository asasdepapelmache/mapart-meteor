package com.mapartmeteor.nav;

import com.mapartmeteor.plan.MapartPlan;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Small A* over blocks the player can stand on. It never breaks or places anything and only walks, jumps one block
 * up and drops at most {@link #MAX_DROP} blocks, which is all a mapart needs.
 */
public final class PathFinder {
    private static final int MAX_EXPANSIONS = 20_000;
    private static final int MAX_DROP = 3;
    private static final double EYE_HEIGHT = 1.62;

    private PathFinder() {
    }

    private static final class Node {
        final BlockPos pos;
        Node parent;
        double cost;
        boolean closed;

        Node(BlockPos pos) {
            this.pos = pos;
        }
    }

    private record Open(Node node, double cost, double score) {
    }

    /** Path from the player to a spot from which {@code target} is in reach (both ends included), or null. */
    public static List<BlockPos> find(World world, BlockPos start, BlockPos target, double reach) {
        Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
        PriorityQueue<Open> open = new PriorityQueue<>((a, b) -> Double.compare(a.score, b.score));

        Node first = new Node(start);
        nodes.put(start.asLong(), first);
        open.add(new Open(first, 0, heuristic(start, target, reach)));

        List<BlockPos> next = new ArrayList<>(12);
        for (int expansions = 0; !open.isEmpty() && expansions < MAX_EXPANSIONS; ) {
            Open entry = open.poll();
            Node node = entry.node;
            if (node.closed || entry.cost > node.cost) continue;
            node.closed = true;
            expansions++;

            if (inReach(node.pos, target, reach)) return trace(node);

            next.clear();
            neighbours(world, node.pos, next);
            for (BlockPos pos : next) {
                Node other = nodes.get(pos.asLong());
                double cost = node.cost + stepCost(node.pos, pos);
                if (other == null) nodes.put(pos.asLong(), other = new Node(pos));
                else if (other.closed || cost >= other.cost) continue;

                other.parent = node;
                other.cost = cost;
                open.add(new Open(other, cost, cost + heuristic(pos, target, reach)));
            }
        }
        return null;
    }

    private static List<BlockPos> trace(Node node) {
        List<BlockPos> path = new ArrayList<>();
        for (Node n = node; n != null; n = n.parent) path.add(n.pos);
        Collections.reverse(path);
        return path;
    }

    private static double heuristic(BlockPos pos, BlockPos target, double reach) {
        double dx = pos.getX() - target.getX(), dz = pos.getZ() - target.getZ();
        return Math.max(0, Math.sqrt(dx * dx + dz * dz) - reach - 1) * 1.001;
    }

    private static double stepCost(BlockPos from, BlockPos to) {
        boolean diagonal = from.getX() != to.getX() && from.getZ() != to.getZ();
        return (diagonal ? 1.4142 : 1) + 0.5 * Math.abs(from.getY() - to.getY());
    }

    /** Whether a player standing at {@code feet} reaches {@code target} without being in its way. */
    public static boolean inReach(BlockPos feet, BlockPos target, double reach) {
        if (feet.equals(target) || feet.up().equals(target)) return false;
        Vec3d eye = new Vec3d(feet.getX() + 0.5, feet.getY() + EYE_HEIGHT, feet.getZ() + 0.5);
        return new Box(target).squaredMagnitude(eye) <= reach * reach;
    }

    private static void neighbours(World world, BlockPos pos, List<BlockPos> out) {
        boolean canJump = isPassable(world, pos.up(2));

        for (Direction dir : Direction.Type.HORIZONTAL) {
            BlockPos side = pos.offset(dir);
            if (canStand(world, side)) out.add(side);
            else if (canJump && canStand(world, side.up())) out.add(side.up());
            else if (isPassable(world, side) && isPassable(world, side.up())) {
                for (int drop = 1; drop <= MAX_DROP; drop++) {
                    BlockPos down = side.down(drop);
                    if (canStand(world, down)) {
                        out.add(down);
                        break;
                    }
                    if (!isPassable(world, down)) break;
                }
            }

            // Diagonals only on flat ground, otherwise a corner could be a hole.
            Direction right = dir.rotateYClockwise();
            BlockPos diagonal = side.offset(right);
            if (canStand(world, diagonal) && canStand(world, side) && canStand(world, pos.offset(right))) out.add(diagonal);
        }
    }

    public static boolean canStand(World world, BlockPos pos) {
        if (!MapartPlan.isLoaded(world, pos) || !isPassable(world, pos.up())) return false;

        BlockState feet = world.getBlockState(pos);
        if (isDangerous(feet) || !feet.getFluidState().isEmpty()) return false;
        VoxelShape feetShape = feet.getCollisionShape(world, pos);
        // Carpets and bottom slabs: the player stands inside their block.
        if (!feetShape.isEmpty()) return feetShape.getMax(Direction.Axis.Y) <= 0.5;

        BlockPos below = pos.down();
        BlockState floor = world.getBlockState(below);
        if (isDangerous(floor)) return false;
        VoxelShape floorShape = floor.getCollisionShape(world, below);
        if (floorShape.isEmpty()) return false;
        double top = floorShape.getMax(Direction.Axis.Y);
        return top > 0.8 && top <= 1;
    }

    private static boolean isPassable(World world, BlockPos pos) {
        BlockState state = world.getBlockState(pos);
        return state.getFluidState().isEmpty() && !isDangerous(state) && state.getCollisionShape(world, pos).isEmpty();
    }

    private static boolean isDangerous(BlockState state) {
        return state.isOf(Blocks.CACTUS) || state.isOf(Blocks.MAGMA_BLOCK) || state.isOf(Blocks.FIRE) || state.isOf(Blocks.SOUL_FIRE)
            || state.isOf(Blocks.CAMPFIRE) || state.isOf(Blocks.SOUL_CAMPFIRE) || state.isOf(Blocks.POWDER_SNOW)
            || state.isOf(Blocks.SWEET_BERRY_BUSH) || state.isOf(Blocks.WITHER_ROSE) || state.isOf(Blocks.COBWEB);
    }

    /** The block the player stands on top of, even while hanging over an edge. Null when there is none. */
    public static BlockPos feetOf(World world, PlayerEntity player) {
        BlockPos center = BlockPos.ofFloored(player.getX(), player.getY() + 0.1, player.getZ());
        if (canStand(world, center)) return center;

        BlockPos best = null;
        double bestDistance = 0.8 * 0.8 + 0.01;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos pos = center.add(dx, 0, dz);
                double x = pos.getX() + 0.5 - player.getX(), z = pos.getZ() + 0.5 - player.getZ();
                double distance = x * x + z * z;
                if (distance < bestDistance * (dx != 0 && dz != 0 ? 2 : 1) && canStand(world, pos)) {
                    best = pos;
                    bestDistance = distance;
                }
            }
        }
        return best;
    }
}
