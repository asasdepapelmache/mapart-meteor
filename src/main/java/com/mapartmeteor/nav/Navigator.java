package com.mapartmeteor.nav;

import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Brings the player within reach of a block, using Baritone or the built-in walker. */
public final class Navigator {
    public enum Status { Arrived, Moving, Failed }

    private static final int STUCK_TICKS = 40;
    private static final int MAX_RETRIES = 3;
    private static final int BARITONE_IDLE_TICKS = 5;
    /** Closer than this, "no path" from our own search is final and Baritone isn't asked for a second opinion. */
    private static final int NEAR = 32;

    private final Walker walker = new Walker();
    private final BaritoneMover baritone;

    private BlockPos target;
    private boolean hasPath, sprint, baritoneMoving;
    private int stillTicks, idleTicks, retries;
    private Vec3d lastPos = Vec3d.ZERO;

    public Navigator(boolean useBaritone, boolean sprint) {
        this.sprint = sprint;
        this.baritone = useBaritone ? new BaritoneMover() : null;
        if (baritone != null) baritone.begin();
    }

    public void setSprint(boolean sprint) {
        this.sprint = sprint;
    }

    public Status tick(BlockPos newTarget, double reach) {
        if (!newTarget.equals(target)) {
            target = newTarget;
            hasPath = false;
            stillTicks = retries = 0;
        }

        // Never replan in mid-air: the walker finishes its jump or drop first.
        if (!mc.player.isOnGround() && walker.isActive()) {
            walker.tick(sprint);
            return Status.Moving;
        }

        BlockPos feet = PathFinder.feetOf(mc.world, mc.player);
        if (feet != null && mc.player.isOnGround() && PathFinder.inReach(feet, target, reach)) {
            stop();
            return Status.Arrived;
        }

        Vec3d pos = mc.player.getEntityPos();
        if (pos.squaredDistanceTo(lastPos) > 0.25) {
            lastPos = pos;
            stillTicks = 0;
        } else if (++stillTicks > STUCK_TICKS) {
            stillTicks = 0;
            hasPath = false;
            if (++retries > MAX_RETRIES) {
                stop();
                return Status.Failed;
            }
        }

        // Baritone went idle without arriving: it found no path, so don't wait for the stuck timer.
        if (hasPath && baritoneMoving) {
            idleTicks = baritone.isActive() ? 0 : idleTicks + 1;
            if (idleTicks > BARITONE_IDLE_TICKS) {
                hasPath = false;
                retries = MAX_RETRIES;
            }
        }

        if (!hasPath) {
            if (!mc.player.isOnGround()) return Status.Moving;

            List<BlockPos> path = feet == null ? null : PathFinder.find(mc.world, feet, target, reach);
            // The last retry goes without Baritone, which refuses some paths that are fine.
            boolean useBaritone = baritone != null && (path != null ? retries < MAX_RETRIES : feet == null || !feet.isWithinDistance(target, NEAR));
            if (useBaritone) {
                walker.stop();
                if (path != null) baritone.goTo(path.getLast());
                else baritone.goNear(target, reach);
            } else if (path != null) {
                if (baritone != null) baritone.stop();
                walker.follow(path, false, retries > 0);
            } else {
                stop();
                return Status.Failed;
            }
            hasPath = true;
            baritoneMoving = useBaritone;
            idleTicks = 0;
        }

        walker.tick(sprint);
        return Status.Moving;
    }

    /** After arriving: moves to the middle of the current block, so the hitbox stops covering its neighbours. */
    public void center() {
        BlockPos feet = PathFinder.feetOf(mc.world, mc.player);
        if (feet != null) {
            walker.follow(List.of(feet), true, true);
            walker.tick(false);
        }
    }

    public boolean shouldClipAtLedge() {
        return walker.isActive() && !walker.isDescending();
    }

    public void stop() {
        hasPath = false;
        walker.stop();
        if (baritone != null) baritone.stop();
    }

    public void close() {
        walker.stop();
        if (baritone != null) baritone.end();
    }
}
