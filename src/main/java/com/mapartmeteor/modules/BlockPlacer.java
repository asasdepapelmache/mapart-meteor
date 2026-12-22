package com.mapartmeteor.modules;

import com.mapartmeteor.plan.MapartPlan;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import meteordevelopment.meteorclient.utils.player.InvUtils;
import meteordevelopment.meteorclient.utils.player.Rotations;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import net.minecraft.block.BlockState;
import net.minecraft.block.FallingBlock;
import net.minecraft.block.ShapeContext;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.enums.SlabType;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntConsumer;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Places the blocks of the plan that are within reach, the way the litematica printer does. */
final class BlockPlacer {
    private final MapartBuilder module;
    private final MapartPlan plan;

    /** Tick of the last attempt for each block, so that a block refused by the server isn't spammed. */
    private final Long2LongOpenHashMap attempts = new Long2LongOpenHashMap();
    private final long[] slotUsed = new long[9];
    private long tick, lastInventoryMove;
    private int timer, pending;

    BlockPlacer(MapartBuilder module, MapartPlan plan) {
        this.module = module;
        this.plan = plan;
        attempts.defaultReturnValue(Long.MIN_VALUE / 2);
        lastInventoryMove = Long.MIN_VALUE / 2;
    }

    /** Roughly how many ticks it will take to place everything that is in range now. */
    double ticksToFinish() {
        return pending * (module.placeDelay.get() + 1.0) / module.blocksPerTick.get();
    }

    /**
     * Runs once per tick, calling {@code onPlaced} with the index of each placed block.
     *
     * @param limit last index that may be placed, the material for later blocks isn't there
     */
    void tick(int limit, IntConsumer onPlaced) {
        tick++;
        if (tick % 200 == 0) attempts.values().removeIf(t -> tick - t > 200);

        if (timer < module.placeDelay.get()) {
            timer++;
            return;
        }

        List<Integer> candidates = findCandidates(limit);
        sort(candidates);
        pending = candidates.size();

        int placed = 0;
        for (int i : candidates) {
            BlockPos pos = plan.pos(i);
            // Checked again here because the previous placements of this tick may have changed the surroundings.
            BlockHitResult hit = canPlace(i) ? findHit(pos, plan.state(i)) : null;
            if (hit == null) continue;

            int slot = prepareSlot(plan.item(i));
            if (slot == -1) continue;

            attempts.put(pos.asLong(), tick);
            slotUsed[slot] = tick;
            place(hit, slot, plan.item(i));
            onPlaced.accept(i);

            timer = 0;
            pending--;
            if (++placed >= module.blocksPerTick.get()) return;
        }
    }

    private List<Integer> findCandidates(int limit) {
        List<Integer> candidates = new ArrayList<>();
        Vec3d eye = mc.player.getEyePos();
        double range = module.range.get();

        BlockPos min = BlockPos.ofFloored(eye.subtract(range));
        BlockPos max = BlockPos.ofFloored(eye.add(range));
        for (BlockPos pos : BlockPos.iterate(min, max)) {
            int i = plan.indexOf(pos.asLong());
            if (i == -1 || i > limit) continue;
            plan.refresh(mc.world, i);
            if (!plan.isDone(i) && inRange(eye, pos, range) && canPlace(i)) candidates.add(i);
        }
        return candidates;
    }

    private void sort(List<Integer> candidates) {
        Vec3d eye = mc.player.getEyePos();
        Comparator<Integer> distance = Comparator.comparingDouble(i -> plan.pos(i).getSquaredDistance(eye));
        candidates.sort(switch (module.placeOrder.get()) {
            case Nearest -> distance;
            case Furthest -> distance.reversed();
            case DownTop -> Comparator.<Integer>comparingInt(i -> plan.pos(i).getY()).thenComparing(distance);
            case TopDown -> Comparator.<Integer>comparingInt(i -> -plan.pos(i).getY()).thenComparing(distance);
            case Line -> Comparator.naturalOrder();
        });
    }

    static boolean inRange(Vec3d eye, BlockPos pos, double range) {
        return new Box(pos).squaredMagnitude(eye) <= range * range;
    }

    private boolean canPlace(int i) {
        BlockPos pos = plan.pos(i);
        return tick - attempts.get(pos.asLong()) > module.retryDelay.get()
            && isSupported(i)
            && mc.world.canPlace(plan.state(i), pos, ShapeContext.absent());
    }

    /** Whether the world currently allows this block to be placed, no matter where the player is. */
    boolean isSupported(int i) {
        BlockPos pos = plan.pos(i);
        BlockState state = plan.state(i);
        if (!mc.world.getBlockState(pos).isReplaceable() || mc.world.isOutOfHeightLimit(pos)) return false;
        if (!state.canPlaceAt(mc.world, pos)) return false;
        // Sand, gravel and concrete powder would just fall.
        if (state.getBlock() instanceof FallingBlock && FallingBlock.canFallThrough(mc.world.getBlockState(pos.down()))) return false;
        if (module.airPlace.get()) return true;

        for (Direction side : Direction.values()) {
            if (isPlaceSide(pos, state, side)) return true;
        }
        return false;
    }

    /** Whether the block can be placed by clicking on its neighbour at {@code side}. */
    private boolean isPlaceSide(BlockPos pos, BlockState state, Direction side) {
        BlockState neighbour = mc.world.getBlockState(pos.offset(side));
        if (neighbour.isAir() || neighbour.isReplaceable() || !neighbour.getFluidState().isEmpty() || BlockUtils.isClickable(neighbour.getBlock())) return false;
        if (!module.advanced.get()) return true;

        if (state.contains(Properties.AXIS) && state.get(Properties.AXIS) != side.getAxis()) return false;
        if (state.getBlock() instanceof SlabBlock && side.getAxis().isVertical()) {
            // Clicking on the same slab would merge both into a double slab.
            if (neighbour.isOf(state.getBlock()) && neighbour.get(SlabBlock.TYPE) != SlabType.DOUBLE) return false;
            SlabType type = state.get(SlabBlock.TYPE);
            return type == SlabType.DOUBLE || (type == SlabType.TOP) == (side == Direction.UP);
        }
        return true;
    }

    private BlockHitResult findHit(BlockPos pos, BlockState state) {
        Vec3d eye = mc.player.getEyePos();
        Vec3d center = Vec3d.ofCenter(pos);
        SlabType slab = module.advanced.get() && state.getBlock() instanceof SlabBlock ? state.get(SlabBlock.TYPE) : SlabType.DOUBLE;

        BlockHitResult best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Direction side : Direction.values()) {
            if (!isPlaceSide(pos, state, side)) continue;

            Vec3d hitPos = center.add(side.getDoubleVector().multiply(0.5));
            if (side.getAxis().isHorizontal() && slab != SlabType.DOUBLE) hitPos = hitPos.add(0, slab == SlabType.TOP ? 0.25 : -0.25, 0);

            BlockHitResult hit = new BlockHitResult(hitPos, side.getOpposite(), pos.offset(side), false);
            double distance = hitPos.squaredDistanceTo(eye);
            if (distance < bestDistance && (module.placeThroughWall.get() || isVisible(eye, hit))) {
                best = hit;
                bestDistance = distance;
            }
        }
        if (best != null || !module.airPlace.get()) return best;

        // Air place: click on the block's own position, with the face that gives the wanted orientation.
        Direction face = Direction.UP;
        if (module.advanced.get() && state.contains(Properties.AXIS)) face = Direction.from(state.get(Properties.AXIS), Direction.AxisDirection.POSITIVE);
        else if (slab == SlabType.TOP) face = Direction.DOWN;

        if (!module.placeThroughWall.get() && raycast(eye, center).getType() != HitResult.Type.MISS) return null;
        return new BlockHitResult(center, face, pos, false);
    }

    private boolean isVisible(Vec3d eye, BlockHitResult hit) {
        // Aim slightly into the neighbour, a ray that ends exactly on the face may miss it.
        Vec3d inside = hit.getPos().subtract(hit.getSide().getDoubleVector().multiply(0.01));
        BlockHitResult result = raycast(eye, inside);
        return result.getType() == HitResult.Type.BLOCK && result.getBlockPos().equals(hit.getBlockPos()) && result.getSide() == hit.getSide();
    }

    private BlockHitResult raycast(Vec3d from, Vec3d to) {
        return mc.world.raycast(new RaycastContext(from, to, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, mc.player));
    }

    private void place(BlockHitResult hit, int slot, Item item) {
        Runnable action = () -> {
            if (mc.player == null || mc.player.currentScreenHandler != mc.player.playerScreenHandler) return;
            if (!mc.player.getInventory().getStack(slot).isOf(item)) return;

            InvUtils.swap(slot, module.returnSlot.get());
            BlockUtils.interact(hit, Hand.MAIN_HAND, module.swing.get());
            if (module.returnSlot.get()) InvUtils.swapBack();
        };

        if (module.rotate.get()) {
            Rotations.rotate(Rotations.getYaw(hit.getPos()), Rotations.getPitch(hit.getPos()), 50, module.clientSideRotation.get(), action);
        } else {
            action.run();
        }
    }

    /** Hotbar slot holding the item, bringing it from the inventory if needed. -1 when it isn't available now. */
    private int prepareSlot(Item item) {
        int selected = mc.player.getInventory().getSelectedSlot();
        if (stack(selected).isOf(item)) return selected;
        for (int slot = 0; slot < 9; slot++) {
            if (stack(slot).isOf(item)) return slot;
        }

        if (tick - lastInventoryMove < module.inventoryDelay.get()) return -1;

        if (mc.player.isInCreativeMode()) {
            int slot = slotToReplace();
            ItemStack stack = new ItemStack(item);
            mc.player.getInventory().setStack(slot, stack);
            mc.interactionManager.clickCreativeStack(stack, 36 + slot);
            lastInventoryMove = tick;
            return slot;
        }

        for (int from = 9; from < 36; from++) {
            if (!stack(from).isOf(item)) continue;
            int slot = slotToReplace();
            InvUtils.quickSwap().fromId(slot).to(from);
            lastInventoryMove = tick;
            return slot;
        }
        return -1;
    }

    /** An empty hotbar slot, or else the one whose block was used the longest ago. Tools and food are kept. */
    private int slotToReplace() {
        int best = -1;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = stack(slot);
            if (stack.isEmpty()) return slot;
            if (isKept(stack)) continue;
            if (best == -1 || slotUsed[slot] < slotUsed[best]) best = slot;
        }
        return best == -1 ? mc.player.getInventory().getSelectedSlot() : best;
    }

    private static boolean isKept(ItemStack stack) {
        return stack.isDamageable() || stack.contains(DataComponentTypes.FOOD);
    }

    private static ItemStack stack(int slot) {
        return mc.player.getInventory().getStack(slot);
    }
}
