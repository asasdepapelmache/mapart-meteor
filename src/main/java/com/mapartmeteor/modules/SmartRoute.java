package com.mapartmeteor.modules;

import com.mapartmeteor.nav.PathFinder;
import com.mapartmeteor.plan.MapartPlan;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import java.util.List;
import java.util.function.IntPredicate;

/** Picks the next block by the real walking distance, finishing corners and leftovers before moving on. */
final class SmartRoute {
    /** Blocks of detour worth taking for each side of a block that is already finished. */
    private static final double LEFTOVER_BONUS = 0.6;
    private static final double MAX_BONUS = 8 * LEFTOVER_BONUS;

    record Choice(int target, List<BlockPos> path) {
    }

    private SmartRoute() {
    }

    static Choice find(World world, MapartPlan plan, BlockPos feet, double reach, int limit, IntPredicate allowed) {
        double[] best = {Double.POSITIVE_INFINITY};
        int[] target = {-1};
        int radius = (int) Math.ceil(reach);

        List<BlockPos> path = PathFinder.explore(world, feet, (spot, cost) -> {
            for (int x = spot.getX() - radius; x <= spot.getX() + radius; x++) {
                for (int z = spot.getZ() - radius; z <= spot.getZ() + radius; z++) {
                    if (!plan.hasMissing(x, z)) continue;
                    double score = cost - LEFTOVER_BONUS * finishedSides(plan, x, z);
                    if (score >= best[0]) continue;

                    for (int i : plan.column(x, z)) {
                        if (i <= limit && !plan.isDone(i) && PathFinder.inReach(spot, plan.pos(i), reach) && allowed.test(i)) {
                            best[0] = score;
                            target[0] = i;
                            break;
                        }
                    }
                }
            }
            return best[0];
        }, MAX_BONUS);

        return path == null ? null : new Choice(target[0], path);
    }

    private static int finishedSides(MapartPlan plan, int x, int z) {
        int count = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx != 0 || dz != 0) && !plan.hasMissing(x + dx, z + dz)) count++;
            }
        }
        return count;
    }
}
