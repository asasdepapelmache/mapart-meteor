package com.mapartmeteor.nav;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalBlock;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;

/** The only class that touches Baritone: it must not be loaded when Baritone isn't installed. */
final class BaritoneMover {
    private final List<Runnable> restore = new ArrayList<>();

    private static IBaritone baritone() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    /** Stops Baritone from breaking the map or filling it with throwaway blocks. Undone by {@link #end()}. */
    void begin() {
        if (!restore.isEmpty()) return;
        Settings settings = BaritoneAPI.getSettings();
        override(settings.allowBreak, false);
        override(settings.allowPlace, false);
        override(settings.allowInventory, false);
        override(settings.allowParkour, false);
        override(settings.allowParkourPlace, false);
    }

    void end() {
        stop();
        restore.forEach(Runnable::run);
        restore.clear();
    }

    private <T> void override(Settings.Setting<T> setting, T value) {
        T old = setting.value;
        restore.add(() -> setting.value = old);
        setting.value = value;
    }

    void goTo(BlockPos feet) {
        baritone().getCustomGoalProcess().setGoalAndPath(new GoalBlock(feet));
    }

    void goNear(PathFinder.Goal goal) {
        baritone().getCustomGoalProcess().setGoalAndPath(new GoalAdapter(goal));
    }

    boolean isActive() {
        return baritone().getCustomGoalProcess().isActive();
    }

    void stop() {
        if (isActive()) baritone().getPathingBehavior().cancelEverything();
    }

    private record GoalAdapter(PathFinder.Goal goal) implements Goal {
        @Override
        public boolean isInGoal(int x, int y, int z) {
            return goal.isReached(new BlockPos(x, y, z));
        }

        @Override
        public double heuristic(int x, int y, int z) {
            BlockPos target = goal.target();
            return isInGoal(x, y, z) ? 0 : GoalBlock.calculate(x - target.getX(), y - target.getY(), z - target.getZ());
        }
    }
}
