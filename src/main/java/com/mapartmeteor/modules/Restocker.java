package com.mapartmeteor.modules;

import com.mapartmeteor.nav.Navigator;
import com.mapartmeteor.plan.MapartPlan;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Walks to the registered containers and takes the blocks needed for the next part of the map. */
final class Restocker {
    private static final double REACH = 3.5;
    private static final int OPEN_TIMEOUT = 20;
    private static final int OPEN_ATTEMPTS = 3;

    private final MapartBuilder module;
    private final MapartPlan plan;

    /** What was left in each container when it was last closed. Containers never opened are not in the map. */
    private final Map<BlockPos, Map<Item, Integer>> contents = new HashMap<>();
    /** Amount of each item the inventory should hold when done. */
    private final Map<Item, Integer> goal = new LinkedHashMap<>();
    private BlockPos chest;
    private boolean active;
    private int timer, openAttempts;

    Restocker(MapartBuilder module, MapartPlan plan) {
        this.module = module;
        this.plan = plan;
    }

    boolean isActive() {
        return active;
    }

    /** Whether some container has, or may have, the item. */
    boolean canSupply(Item item) {
        for (BlockPos pos : module.chests()) {
            Map<Item, Integer> known = contents.get(pos);
            if (known == null || known.getOrDefault(item, 0) > 0) return true;
        }
        return false;
    }

    /** Starts a trip. False if there is no room in the inventory or nothing to get. */
    boolean start() {
        goal.clear();
        planGoal();
        chest = nextChest();
        active = chest != null;
        timer = openAttempts = 0;
        return active;
    }

    /** Reserves inventory slots for the next blocks in build order until the inventory would be full. */
    private void planGoal() {
        Map<Item, Integer> have = countItems();
        Map<Item, Integer> capacity = new HashMap<>();
        int free = 0;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getStack(slot);
            if (stack.isEmpty()) free++;
            else if (stack.getComponentChanges().isEmpty()) capacity.merge(stack.getItem(), stack.getMaxCount(), Integer::sum);
        }

        Map<Item, Integer> needed = new LinkedHashMap<>();
        for (int i = plan.nextMissing(0); i != -1; i = plan.nextMissing(i + 1)) {
            Item item = plan.item(i);
            int amount = needed.merge(item, 1, Integer::sum);
            if (amount <= have.getOrDefault(item, 0) || !canSupply(item)) continue;
            if (amount > capacity.getOrDefault(item, 0)) {
                if (free == 0) break;
                free--;
                capacity.merge(item, item.getMaxCount(), Integer::sum);
            }
            goal.put(item, amount);
        }
    }

    private BlockPos nextChest() {
        BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (BlockPos pos : module.chests()) {
            Map<Item, Integer> known = contents.get(pos);
            boolean useful = goal.keySet().stream().anyMatch(item -> isShort(item) && (known == null || known.getOrDefault(item, 0) > 0));
            double distance = pos.getSquaredDistance(mc.player.getEntityPos());
            if (useful && distance < bestDistance) {
                best = pos;
                bestDistance = distance;
            }
        }
        return best;
    }

    private boolean isShort(Item item) {
        return countItems().getOrDefault(item, 0) < goal.getOrDefault(item, 0);
    }

    void tick(Navigator navigator) {
        ScreenHandler handler = mc.player.currentScreenHandler;
        if (handler != mc.player.playerScreenHandler) {
            navigator.stop();
            takeItems(handler);
            return;
        }

        switch (navigator.tick(chest, REACH)) {
            case Moving -> timer = 0;
            case Failed -> giveUp("Não consegui chegar no baú em %s.");
            case Arrived -> {
                // Two ticks for the player to stop (and stop sneaking), then wait for the server to open it.
                if (timer++ == 2) open();
                else if (timer > OPEN_TIMEOUT) {
                    timer = 0;
                    if (++openAttempts >= OPEN_ATTEMPTS) giveUp("Não consegui abrir o baú em %s.");
                }
            }
        }
    }

    private void open() {
        Vec3d center = Vec3d.ofCenter(chest);
        Vec3d look = mc.player.getEyePos().subtract(center);
        Direction face = Direction.getFacing(look);
        BlockHitResult hit = new BlockHitResult(center.add(face.getDoubleVector().multiply(0.4)), face, chest, false);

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
            if (isShort(slot.getStack().getItem()) && slot.getStack().getComponentChanges().isEmpty() && hasRoomFor(slot.getStack())) {
                InvUtils.shiftClick().slotId(slot.id);
                return;
            }
        }

        Map<Item, Integer> left = new HashMap<>();
        for (Slot slot : handler.slots) {
            if (!(slot.inventory instanceof PlayerInventory) && slot.hasStack() && slot.getStack().getComponentChanges().isEmpty()) {
                left.merge(slot.getStack().getItem(), slot.getStack().getCount(), Integer::sum);
            }
        }
        contents.put(chest, left);
        mc.player.closeHandledScreen();
        advance();
    }

    private static boolean hasRoomFor(ItemStack wanted) {
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = mc.player.getInventory().getStack(slot);
            if (stack.isEmpty() || ItemStack.areItemsAndComponentsEqual(stack, wanted) && stack.getCount() < stack.getMaxCount()) return true;
        }
        return false;
    }

    private void giveUp(String message) {
        module.warning(message, chest.toShortString());
        contents.put(chest, Map.of());
        advance();
    }

    private void advance() {
        timer = openAttempts = 0;
        BlockPos previous = chest;
        chest = nextChest();
        // A full inventory leaves the goal unmet with items still in the same chest.
        if (chest == null || chest.equals(previous)) active = false;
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
