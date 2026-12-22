package com.mapartmeteor.nav;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Follows a path by pressing the movement keys. Used without Baritone and to center the player on a block. */
final class Walker {
    private List<BlockPos> path;
    private int step;
    private boolean pressing, precise;

    void follow(List<BlockPos> path, boolean precise, boolean centerFirst) {
        this.path = path;
        this.precise = precise;
        // Center on the first block before climbing or dropping, to not get caught on the corner of another column.
        this.step = path.size() > 1 && !centerFirst && path.get(0).getY() == path.get(1).getY() ? 1 : 0;
    }

    boolean isActive() {
        return path != null;
    }

    void stop() {
        path = null;
        release();
    }

    void release() {
        if (!pressing) return;
        pressing = false;
        mc.options.forwardKey.setPressed(false);
        mc.options.jumpKey.setPressed(false);
        mc.options.sneakKey.setPressed(false);
        mc.options.sprintKey.setPressed(false);
    }

    /** True while the next step is on a lower block, so the ledge protection has to let the player fall. */
    boolean isDescending() {
        return path != null && path.get(step).getY() < mc.player.getY() - 0.4;
    }

    /** Whether the path bends or changes height at the current step. */
    private boolean isTurn() {
        BlockPos node = path.get(step), next = path.get(step + 1);
        if (node.getY() != next.getY()) return true;
        return step > 0 && !next.subtract(node).equals(node.subtract(path.get(step - 1)));
    }

    void tick(boolean sprint, boolean sprintJump) {
        if (path == null) return;

        double x = mc.player.getX(), z = mc.player.getZ();
        BlockPos node = path.get(step);
        boolean onGround = mc.player.isOnGround();

        // Cut corners: go straight to the furthest step that can be reached in a line.
        while (onGround && !precise && step < path.size() - 1 && isLevel(node)) {
            BlockPos next = path.get(step + 1);
            if (next.getY() != node.getY() || !PathFinder.isLineClear(mc.world, x, z, next.getX() + 0.5, next.getZ() + 0.5, next.getY())) break;
            node = next;
            step++;
        }

        boolean last = step == path.size() - 1;
        double distance = distanceTo(node);
        if (isLevel(node) && distance < (last && precise ? 0.1 : last || isTurn() ? 0.2 : 0.4)) {
            if (last) {
                stop();
                return;
            }
            node = path.get(++step);
            last = step == path.size() - 1;
            distance = distanceTo(node);
        }

        double dx = node.getX() + 0.5 - x, dz = node.getZ() + 0.5 - z;
        boolean running = sprint && isLevel(node) && distance > 1.5;
        // A sprint jump covers about four blocks, so leave room to land on the line we checked.
        boolean leap = running && sprintJump && onGround && distance > 5 && mc.player.isSprinting()
            && PathFinder.isLineClear(mc.world, x, z, node.getX() + 0.5, node.getZ() + 0.5, node.getY())
            && PathFinder.hasHeadroom(mc.world, x, z, dx / distance, dz / distance, node.getY(), 5);
        // Standing on a carpet or slab already lifts the player a bit, hence the 0.6 (step height).
        boolean climb = onGround && node.getY() - mc.player.getY() > 0.6 && distance < 1.3;

        pressing = true;
        mc.player.setYaw((float) MathHelper.wrapDegrees(Math.toDegrees(Math.atan2(dz, dx)) - 90));
        mc.options.forwardKey.setPressed(true);
        mc.options.jumpKey.setPressed(leap || climb);
        mc.options.sneakKey.setPressed(last && precise && distance < 0.7);
        mc.options.sprintKey.setPressed(running);
    }

    private static boolean isLevel(BlockPos node) {
        return Math.abs(mc.player.getY() - node.getY()) < 0.6;
    }

    private static double distanceTo(BlockPos node) {
        return Math.hypot(node.getX() + 0.5 - mc.player.getX(), node.getZ() + 0.5 - mc.player.getZ());
    }
}
