package com.mapartmeteor.modules;

import com.mapartmeteor.nav.Navigator;
import com.mapartmeteor.nav.PathFinder;
import com.mapartmeteor.plan.MapartPlan;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;

import java.util.List;
import java.util.Set;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Throws away the carpets the map has no use for, somewhere the bot won't walk over them again. */
final class Disposer {
    /** Where a stack thrown straight ahead ends up, more or less. */
    private static final int THROW_DISTANCE = 3;
    private static final int STATION_DISTANCE = 4;
    /** Blocks of detour worth taking to throw the items further away from the stations. */
    private static final double MAX_BONUS = 6;
    private static final int THROW_DELAY = 2;
    private static final int RETRY_TICKS = 1200;

    private final MapartBuilder module;
    private final MapartPlan plan;

    private Set<Item> needed = Set.of();
    /** Picked on the first use when the user didn't mark one, and then kept so that everything goes to one place. */
    private BlockPos autoSpot;
    private BlockPos spot;
    private boolean active;
    private int timer;
    private long blockedUntil;

    Disposer(MapartBuilder module, MapartPlan plan) {
        this.module = module;
        this.plan = plan;
    }

    boolean isActive() {
        return active;
    }

    /** Starts throwing things away. False if there is nothing to throw or nowhere to do it. */
    boolean start(long tick) {
        if (!module.dropUnused.get() || tick < blockedUntil || mc.player.isInCreativeMode()) return false;
        needed = plan.missingItems().keySet();
        if (findJunk() == -1) return false;

        // Any problem from here on shouldn't be retried right away.
        blockedUntil = tick + RETRY_TICKS;
        spot = module.trash();
        if (spot == null) {
            if (autoSpot == null) autoSpot = findSpot();
            spot = autoSpot;
        }
        if (spot == null) {
            module.warning("Não achei um canto para jogar os carpetes que sobram. Marque a lixeira na tela de baús.");
            return false;
        }
        timer = 0;
        active = true;
        return true;
    }

    void tick(Navigator navigator) {
        switch (navigator.tick(new PathFinder.Throw(spot))) {
            case Moving -> timer = 0;
            case Failed -> {
                module.warning("Não consegui chegar na lixeira em %s.", spot.toShortString());
                active = false;
            }
            case Arrived -> {
                double dx = spot.getX() + 0.5 - mc.player.getX(), dz = spot.getZ() + 0.5 - mc.player.getZ();
                float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90;
                mc.player.setYaw(mc.player.getYaw() + MathHelper.wrapDegrees(yaw - mc.player.getYaw()));
                mc.player.setPitch(0);
                // Give the server time to know where we are looking before the first one.
                if (++timer < 5 || timer % THROW_DELAY != 0) return;

                int slot = findJunk();
                if (slot != -1 && timer < 5 + 40 * THROW_DELAY) {
                    InvUtils.drop().slot(slot);
                    return;
                }
                active = false;
                if (slot == -1) blockedUntil = 0;
            }
        }
    }

    private int findJunk() {
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getStack(slot);
            // Renamed ones and the like are probably being kept for a reason.
            if (stack.isIn(ItemTags.WOOL_CARPETS) && stack.getComponentChanges().isEmpty() && !needed.contains(stack.getItem())) return slot;
        }
        return -1;
    }

    /** A place outside the map and away from the stations, that can be reached by a throw. */
    private BlockPos findSpot() {
        BlockPos feet = PathFinder.feetOf(mc.world, mc.player);
        if (feet == null) return null;
        List<BlockPos> path = PathFinder.explore(mc.world, feet, (pos, cost) -> {
            double best = Double.POSITIVE_INFINITY;
            for (Direction dir : Direction.Type.HORIZONTAL) best = Math.min(best, cost - rate(pos, dir));
            return best;
        }, MAX_BONUS);
        if (path == null) return null;

        BlockPos from = path.getLast();
        Direction best = Direction.NORTH;
        for (Direction dir : Direction.Type.HORIZONTAL) {
            if (rate(from, dir) > rate(from, best)) best = dir;
        }
        return from.offset(best, THROW_DISTANCE);
    }

    /** How good it is to throw things in a direction, negative infinity when they would get in the way. */
    private double rate(BlockPos from, Direction dir) {
        for (int i = 1; i <= THROW_DISTANCE; i++) {
            BlockPos pos = from.offset(dir, i).up();
            if (!mc.world.getBlockState(pos).getCollisionShape(mc.world, pos).isEmpty()) return Double.NEGATIVE_INFINITY;
        }

        BlockPos landing = from.offset(dir, THROW_DISTANCE);
        if (plan.isInside(landing.getX(), landing.getZ(), 2)) return Double.NEGATIVE_INFINITY;
        double nearest = MAX_BONUS * 2;
        for (Station station : module.stations()) {
            nearest = Math.min(nearest, Math.hypot(station.pos().getX() - landing.getX(), station.pos().getZ() - landing.getZ()));
        }
        return nearest < STATION_DISTANCE ? Double.NEGATIVE_INFINITY : nearest / 2;
    }
}
