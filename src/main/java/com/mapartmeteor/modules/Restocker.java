package com.mapartmeteor.modules;

import com.mapartmeteor.nav.Navigator;
import com.mapartmeteor.nav.PathFinder;
import com.mapartmeteor.plan.MapartPlan;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Visits the stations and takes the blocks needed for the next part of the map. */
final class Restocker {
    private static final double REACH = 3.5;
    private static final int OPEN_TIMEOUT = 20;
    private static final int OPEN_ATTEMPTS = 3;
    /** How far from a ground station its items may have rolled. */
    private static final int GROUND_RADIUS = 5;

    /** What a station had left when we last visited it, valid until the given tick. */
    private record Stock(Map<Item, Integer> items, long until) {
    }

    private final MapartBuilder module;
    private final MapartPlan plan;

    /** Stations not visited yet are missing here, they are assumed to have everything. */
    private final Map<Station, Stock> stocks = new HashMap<>();
    /** Amount of each item the inventory should hold when done. */
    private final Map<Item, Integer> goal = new LinkedHashMap<>();
    private Station station;
    private boolean active;
    private int timer, openAttempts, waited, lastCount;
    private long tick;

    Restocker(MapartBuilder module, MapartPlan plan) {
        this.module = module;
        this.plan = plan;
    }

    boolean isActive() {
        return active;
    }

    Station station() {
        return active ? station : null;
    }

    /** Whether some station has, or may have, the item. */
    boolean canSupply(Item item) {
        for (Station s : module.stations()) {
            if (mayHave(s, item)) return true;
        }
        return false;
    }

    private boolean mayHave(Station s, Item item) {
        if (s.item() != null && s.item() != item) return false;
        Stock stock = stocks.get(s);
        return stock == null || tick > stock.until || stock.items.getOrDefault(item, 0) > 0;
    }

    /** Starts a trip. False if there is no room in the inventory or nothing to get. */
    boolean start() {
        goal.clear();
        planGoal();
        station = nextStation();
        active = station != null;
        reset();
        return active;
    }

    void cancel() {
        active = false;
    }

    private void reset() {
        timer = openAttempts = waited = 0;
        lastCount = -1;
    }

    /** Reserves inventory slots for the next blocks in build order until the inventory would be full. */
    private void planGoal() {
        Map<Item, Integer> have = countItems();
        Map<Item, Integer> capacity = new HashMap<>();
        Map<Item, Boolean> supply = new HashMap<>();
        int free = 0;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getStack(slot);
            if (stack.isEmpty()) free++;
            else if (stack.getComponentChanges().isEmpty()) capacity.merge(stack.getItem(), stack.getMaxCount(), Integer::sum);
        }

        Map<Item, Integer> needed = new HashMap<>();
        for (int i = plan.nextMissing(0); i != -1; i = plan.nextMissing(i + 1)) {
            Item item = plan.item(i);
            int amount = needed.merge(item, 1, Integer::sum);
            if (amount <= have.getOrDefault(item, 0) || !supply.computeIfAbsent(item, this::canSupply)) continue;
            if (amount > capacity.getOrDefault(item, 0)) {
                if (free == 0) break;
                free--;
                capacity.merge(item, item.getMaxCount(), Integer::sum);
            }
            goal.put(item, amount);
        }
    }

    private Station nextStation() {
        Map<Item, Integer> have = countItems();
        Station best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Station s : module.stations()) {
            boolean useful = goal.entrySet().stream().anyMatch(e -> have.getOrDefault(e.getKey(), 0) < e.getValue() && mayHave(s, e.getKey()));
            double distance = s.pos().getSquaredDistance(mc.player.getEntityPos());
            if (useful && distance < bestDistance) {
                best = s;
                bestDistance = distance;
            }
        }
        return best;
    }

    private boolean isShort(Item item) {
        return countItems().getOrDefault(item, 0) < goal.getOrDefault(item, 0);
    }

    void tick(Navigator navigator) {
        tick++;
        if (!module.stations().contains(station)) {
            // Removed in the settings while we were on the way.
            if (mc.player.currentScreenHandler != mc.player.playerScreenHandler) mc.player.closeHandledScreen();
            advance();
            return;
        }

        ScreenHandler handler = mc.player.currentScreenHandler;
        if (handler != mc.player.playerScreenHandler) {
            navigator.stop();
            takeItems(handler);
        } else if (station.ground()) {
            collect(navigator);
        } else {
            switch (navigator.tick(new PathFinder.Reach(station.pos(), REACH))) {
                case Moving -> timer = 0;
                case Failed -> giveUp("Não consegui chegar em %s.");
                case Arrived -> {
                    // Two ticks for the player to stop (and stop sneaking), then wait for the server to open it.
                    if (timer++ == 2) open();
                    else if (timer > OPEN_TIMEOUT) {
                        timer = 0;
                        if (++openAttempts >= OPEN_ATTEMPTS) giveUp("Não consegui abrir %s.");
                    }
                }
            }
        }
    }

    /** Keeps the clock running between trips, so that empty stations get checked again. */
    void idle() {
        tick++;
    }

    private void open() {
        Vec3d center = Vec3d.ofCenter(station.pos());
        Vec3d look = mc.player.getEyePos().subtract(center);
        Direction face = Direction.getFacing(look);
        BlockHitResult hit = new BlockHitResult(center.add(face.getDoubleVector().multiply(0.4)), face, station.pos(), false);

        Runnable action = () -> BlockUtils.interact(hit, Hand.MAIN_HAND, module.swing.get());
        if (module.rotate.get()) Rotations.rotate(Rotations.getYaw(hit.getPos()), Rotations.getPitch(hit.getPos()), 50, action);
        else action.run();
    }

    private void takeItems(ScreenHandler handler) {
        // The contents arrive a moment after the screen opens.
        if (timer <= OPEN_TIMEOUT) timer = OPEN_TIMEOUT + 1;
        if (timer++ < OPEN_TIMEOUT + 5 + module.restockDelay.get()) return;
        timer = OPEN_TIMEOUT + 5;

        for (Slot slot : handler.slots) {
            if (slot.inventory instanceof PlayerInventory || !slot.hasStack()) continue;
            ItemStack stack = slot.getStack();
            if ((station.item() == null || stack.isOf(station.item())) && stack.getComponentChanges().isEmpty() && isShort(stack.getItem()) && hasRoomFor(stack)) {
                InvUtils.shiftClick().slotId(slot.id);
                waited = 0;
                return;
            }
        }

        // The chest of a duper keeps filling up, wait a bit before leaving with less than needed.
        if (isWorthWaiting()) {
            waited += module.restockDelay.get() + 1;
            return;
        }

        Map<Item, Integer> left = new HashMap<>();
        for (Slot slot : handler.slots) {
            if (!(slot.inventory instanceof PlayerInventory) && slot.hasStack() && slot.getStack().getComponentChanges().isEmpty()) {
                left.merge(slot.getStack().getItem(), slot.getStack().getCount(), Integer::sum);
            }
        }
        remember(left);
        mc.player.closeHandledScreen();
        advance();
    }

    /** Walks over the items a duper dropped, or waits for more to fall. */
    private void collect(Navigator navigator) {
        int count = countItems().getOrDefault(station.item(), 0);
        if (count != lastCount) {
            lastCount = count;
            waited = 0;
        }
        if (!isWorthWaiting()) {
            navigator.stop();
            if (isShort(station.item())) remember(Map.of());
            advance();
            return;
        }

        ItemEntity item = nearestItem(Vec3d.ofCenter(station.pos()), GROUND_RADIUS, e -> e.getStack().isOf(station.item()));
        Navigator.Status status = navigator.tick(new PathFinder.Stand(item != null ? item.getBlockPos() : station.pos()));
        if (status == Navigator.Status.Failed) giveUp("Não consegui chegar em %s.");
        // Also counts next to an item that can't be picked up, or we would stay there forever.
        else if (status == Navigator.Status.Arrived) waited++;
    }

    private boolean isWorthWaiting() {
        return station.item() != null && isShort(station.item()) && hasRoomFor(new ItemStack(station.item())) && waited < module.stationWait.get() * 20;
    }

    private void remember(Map<Item, Integer> left) {
        // Only a station of its own color is expected to be refilled.
        stocks.put(station, new Stock(left, station.item() == null ? Long.MAX_VALUE : tick + module.stationRecheck.get() * 20L));
    }

    /** Nearest dropped item the player could walk to. */
    static ItemEntity nearestItem(Vec3d center, double radius, Predicate<ItemEntity> filter) {
        ItemEntity best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ItemEntity entity : mc.world.getEntitiesByClass(ItemEntity.class, Box.of(center, radius * 2, 6, radius * 2), filter)) {
            double distance = entity.squaredDistanceTo(mc.player);
            if (distance < bestDistance && PathFinder.canStand(mc.world, entity.getBlockPos())) {
                best = entity;
                bestDistance = distance;
            }
        }
        return best;
    }

    static boolean hasRoomFor(ItemStack wanted) {
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getStack(slot);
            if (stack.isEmpty() || ItemStack.areItemsAndComponentsEqual(stack, wanted) && stack.getCount() < stack.getMaxCount()) return true;
        }
        return false;
    }

    private void giveUp(String message) {
        module.warning(message, station.label() + " em " + station.pos().toShortString());
        remember(Map.of());
        advance();
    }

    private void advance() {
        reset();
        Station previous = station;
        station = nextStation();
        // A full inventory leaves the goal unmet with items still in the same place.
        if (station == null || station.equals(previous)) active = false;
    }

    static int countFreeSlots() {
        int free = 0;
        for (int slot = 0; slot < 36; slot++) {
            if (mc.player.getInventory().getStack(slot).isEmpty()) free++;
        }
        return free;
    }

    static Map<Item, Integer> countItems() {
        Map<Item, Integer> items = new HashMap<>();
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getStack(slot);
            if (!stack.isEmpty()) items.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }
        return items;
    }
}
