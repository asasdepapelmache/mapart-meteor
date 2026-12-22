package com.mapartmeteor.nav;

import com.mapartmeteor.plan.MapartPlan;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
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

    /** Where a path should end. Records, so that two equal goals compare equal. */
    public interface Goal {
        BlockPos target();

        boolean isReached(BlockPos feet);

        double heuristic(BlockPos feet);
    }

    /** Anywhere the block is in reach from, without standing in its way. */
    public record Reach(BlockPos target, double reach) implements Goal {
        @Override
        public boolean isReached(BlockPos feet) {
            return inReach(feet, target, reach);
        }

        @Override
        public double heuristic(BlockPos feet) {
            return Math.max(0, flatDistance(feet, target) - reach - 1);
        }
    }

    /** On the block itself, or right next to it: close enough to pick up an item lying there. */
    public record Stand(BlockPos target) implements Goal {
        @Override
        public boolean isReached(BlockPos feet) {
            return Math.abs(feet.getX() - target.getX()) + Math.abs(feet.getZ() - target.getZ()) <= 1 && Math.abs(feet.getY() - target.getY()) <= 1;
        }

        @Override
        public double heuristic(BlockPos feet) {
            return Math.max(0, flatDistance(feet, target) - 1);
        }
    }

    /** At the distance from which an item thrown straight ahead lands on the target. */
    public record Throw(BlockPos target) implements Goal {
        @Override
        public boolean isReached(BlockPos feet) {
            double distance = flatDistance(feet, target);
            return distance >= 2.5 && distance <= 3.7 && Math.abs(feet.getY() - target.getY()) <= 2;
        }

        @Override
        public double heuristic(BlockPos feet) {
            return Math.max(0, flatDistance(feet, target) - 4);
        }
    }

    /** Rates a spot for {@link #explore}; lower is better and infinity means there is nothing to do there. */
    public interface Rating {
        double rate(BlockPos feet, double cost);
    }

    private record Open(Node node, double cost, double score) {
    }

    /** Path from {@code start} to the closest spot that satisfies the goal (both ends included), or null. */
    public static List<BlockPos> find(World world, BlockPos start, Goal goal) {
        return search(world, start, goal, null, 0);
    }

    /**
     * Walks outwards in every direction and returns the path to the spot with the best rating, or null. The rating
     * must not be lower than {@code cost - maxBonus}, that is what tells when to stop looking.
     */
    public static List<BlockPos> explore(World world, BlockPos start, Rating rating, double maxBonus) {
        return search(world, start, null, rating, maxBonus);
    }

    private static List<BlockPos> search(World world, BlockPos start, Goal goal, Rating rating, double maxBonus) {
        Node best = null;
        double bestRating = Double.POSITIVE_INFINITY;
        Long2ObjectOpenHashMap<Node> nodes = new Long2ObjectOpenHashMap<>();
        PriorityQueue<Open> open = new PriorityQueue<>((a, b) -> Double.compare(a.score, b.score));

        Node first = new Node(start);
        nodes.put(start.asLong(), first);
        open.add(new Open(first, 0, goal == null ? 0 : goal.heuristic(start)));

        List<BlockPos> next = new ArrayList<>(12);
        for (int expansions = 0; !open.isEmpty() && expansions < MAX_EXPANSIONS; ) {
            Open entry = open.poll();
            Node node = entry.node;
            if (node.closed || entry.cost > node.cost) continue;
            node.closed = true;
            expansions++;

            if (goal != null) {
                if (goal.isReached(node.pos)) return trace(node);
            } else {
                if (node.cost - maxBonus >= bestRating) break;
                double value = rating.rate(node.pos, node.cost);
                if (value < bestRating) {
                    best = node;
                    bestRating = value;
                }
            }

            next.clear();
            neighbours(world, node.pos, next);
            for (BlockPos pos : next) {
                Node other = nodes.get(pos.asLong());
                double cost = node.cost + stepCost(node.pos, pos);
                if (other == null) nodes.put(pos.asLong(), other = new Node(pos));
                else if (other.closed || cost >= other.cost) continue;

                other.parent = node;
                other.cost = cost;
                open.add(new Open(other, cost, cost + (goal == null ? 0 : goal.heuristic(pos) * 1.001)));
            }
        }
        return best == null ? null : trace(best);
    }

    private static List<BlockPos> trace(Node node) {
        List<BlockPos> path = new ArrayList<>();
        for (Node n = node; n != null; n = n.parent) path.add(n.pos);
        Collections.reverse(path);
        return path;
    }

    private static double flatDistance(BlockPos a, BlockPos b) {
        double dx = a.getX() - b.getX(), dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Whether the player can walk in a straight line between two points at the same height. */
    static boolean isLineClear(World world, double fromX, double fromZ, double toX, double toZ, int y) {
        double dx = toX - fromX, dz = toZ - fromZ;
        int samples = (int) Math.ceil(Math.sqrt(dx * dx + dz * dz) / 0.3);
        BlockPos.Mutable pos = new BlockPos.Mutable();
        for (int i = 1; i <= samples; i++) {
            double x = fromX + dx * i / samples, z = fromZ + dz * i / samples;
            for (int corner = 0; corner < 4; corner++) {
                pos.set(MathHelper.floor(x + ((corner & 1) == 0 ? -0.29 : 0.29)), y, MathHelper.floor(z + ((corner & 2) == 0 ? -0.29 : 0.29)));
                if (!canStand(world, pos)) return false;
            }
        }
        return true;
    }

    /** Whether there is room to jump along the first blocks of a line. */
    static boolean hasHeadroom(World world, double x, double z, double dirX, double dirZ, int y, double length) {
        for (double d = 0; d <= length; d += 0.5) {
            BlockPos head = BlockPos.ofFloored(x + dirX * d, y + 2, z + dirZ * d);
            if (!isPassable(world, head) || !isPassable(world, head.up())) return false;
        }
        return true;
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
