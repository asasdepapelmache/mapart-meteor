package com.mapartmeteor.nav;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Follows a path by pressing the movement keys. Used without Baritone and to center the player on a block. */
final class Walker {
    /** Degrees per tick the camera may turn. */
    private static final double MAX_TURN = 35;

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
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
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

    /** Whether the path changes height right before or after the current step. */
    private boolean isStep() {
        int y = path.get(step).getY();
        return Math.abs(mc.player.getY() - y) > 0.4 || step > 0 && path.get(step - 1).getY() != y
            || step < path.size() - 1 && path.get(step + 1).getY() != y;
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
        // Steps up and down need precision, on flat ground it is faster to face the way and keep the speed.
        boolean near = distance < (isStep() ? 1.5 : 0.6);
        turn(near, dx, dz);

        boolean lower = node.getY() < mc.player.getY() - 0.4;
        if (onGround && lower && step > 0) {
            // Aim past the middle of the lower block, the hitbox only leaves the ledge close to it.
            BlockPos from = path.get(step - 1);
            dx += 0.3 * (node.getX() - from.getX());
            dz += 0.3 * (node.getZ() - from.getZ());
        } else {
            // Take the momentum into account to stop on the spot, instead of passing it and coming back.
            boolean brake = onGround ? distance < 0.5 && (last ? precise : isTurn()) : lower || distance < 0.4;
            double glide = !brake ? 0 : onGround ? 1.2 : 5;
            dx -= mc.player.getVelocity().x * glide;
            dz -= mc.player.getVelocity().z * glide;
        }

        // Straight at the camera and to its right.
        double yaw = Math.toRadians(mc.player.getYaw());
        double ahead = dz * Math.cos(yaw) - dx * Math.sin(yaw), side = -dx * Math.cos(yaw) - dz * Math.sin(yaw);

        double angle = MathHelper.wrapDegrees(Math.toDegrees(Math.atan2(dz, dx)) - 90 - mc.player.getYaw());
        // One of the eight directions the movement keys can give: 0 is forward, 2 right, 4 back and 6 left.
        int direction = Math.floorMod(Math.round(angle / 45), 8);
        boolean move = dx * dx + dz * dz > 0.05 * 0.05;
        boolean forward = move && (direction <= 1 || direction == 7), back = move && direction >= 3 && direction <= 5;
        boolean right = move && direction >= 1 && direction <= 3, left = move && direction >= 5;
        if (near && Math.abs(yawToGrid()) < 1) {
            // Correct each axis on its own: being a few pixels off is enough to get caught on the next column.
            forward = ahead > 0.05;
            back = ahead < -0.05;
            right = side > 0.05;
            left = side < -0.05;
        }

        boolean running = sprint && isLevel(node) && distance > 1.5 && direction == 0;
        // A sprint jump covers about four blocks, so leave room to land on the line we checked.
        boolean leap = running && sprintJump && onGround && distance > 5 && Math.abs(angle) < 5 && mc.player.isSprinting()
            && PathFinder.isLineClear(mc.world, x, z, node.getX() + 0.5, node.getZ() + 0.5, node.getY())
            && PathFinder.hasHeadroom(mc.world, x, z, dx / distance, dz / distance, node.getY(), 5);
        // Standing on a carpet or slab already lifts the player a bit, hence the 0.6 (step height).
        boolean climb = onGround && node.getY() - mc.player.getY() > 0.6 && distance < 1.3;

        pressing = true;
        mc.options.forwardKey.setPressed(forward);
        mc.options.rightKey.setPressed(right);
        mc.options.backKey.setPressed(back);
        mc.options.leftKey.setPressed(left);
        mc.options.jumpKey.setPressed(leap || climb);
        mc.options.sneakKey.setPressed(last && precise && distance < 0.7);
        mc.options.sprintKey.setPressed(running);
    }

    /**
     * Looks where it is going on longer stretches. For single steps and corrections the camera only lines up with
     * the blocks and the keys do the rest, otherwise it would spin around on every block.
     */
    private static void turn(boolean near, double dx, double dz) {
        float yaw = mc.player.getYaw();
        double turn = near ? yawToGrid() : MathHelper.wrapDegrees(Math.toDegrees(Math.atan2(dz, dx)) - 90 - yaw);
        mc.player.setYaw(yaw + (float) Math.clamp(turn, -MAX_TURN, MAX_TURN));
    }

    /** Degrees to the nearest of north, south, east and west. */
    private static double yawToGrid() {
        float yaw = mc.player.getYaw();
        return Math.round(yaw / 90) * 90.0 - yaw;
    }

    private static boolean isLevel(BlockPos node) {
        return Math.abs(mc.player.getY() - node.getY()) < 0.6;
    }

    private static double distanceTo(BlockPos node) {
        return Math.hypot(node.getX() + 0.5 - mc.player.getX(), node.getZ() + 0.5 - mc.player.getZ());
    }
}
