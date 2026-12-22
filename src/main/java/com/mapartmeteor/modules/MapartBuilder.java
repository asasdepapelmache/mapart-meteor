package com.mapartmeteor.modules;

import com.mapartmeteor.MapartAddon;
import com.mapartmeteor.nav.Navigator;
import com.mapartmeteor.plan.MapartPlan;
import com.mapartmeteor.plan.PlacementReader;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import meteordevelopment.meteorclient.events.entity.player.ClipAtLedgeEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.pathing.BaritoneUtils;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.item.Item;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MapartBuilder extends Module {
    public enum Movement { Baritone, Walk, None }

    public enum BuildOrder { Lines, Nearest }

    private static final int UNREACHABLE_TICKS = 200;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgMovement = settings.createGroup("Movement");
    private final SettingGroup sgRestock = settings.createGroup("Restock");
    private final SettingGroup sgRender = settings.createGroup("Rendering");

    // General (same options as the litematica printer)

    final Setting<Double> range = sgGeneral.add(new DoubleSetting.Builder()
        .name("printing-range")
        .description("Alcance para colocar blocos.")
        .defaultValue(4)
        .range(2, 6)
        .sliderRange(2, 6)
        .decimalPlaces(1)
        .build()
    );

    final Setting<Integer> placeDelay = sgGeneral.add(new IntSetting.Builder()
        .name("printing-delay")
        .description("Ticks de espera entre uma colocação e outra.")
        .defaultValue(2)
        .range(0, 100)
        .sliderRange(0, 40)
        .build()
    );

    final Setting<Integer> blocksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("blocks/tick")
        .description("Quantos blocos colocar por tick.")
        .defaultValue(1)
        .range(1, 100)
        .sliderRange(1, 20)
        .build()
    );

    final Setting<Boolean> advanced = sgGeneral.add(new BoolSetting.Builder()
        .name("advanced")
        .description("Respeita o eixo dos troncos (muda a cor no mapa) e a metade das lajes.")
        .defaultValue(true)
        .build()
    );

    final Setting<Boolean> airPlace = sgGeneral.add(new BoolSetting.Builder()
        .name("air-place")
        .description("Permite colocar blocos no ar, sem vizinho. Desative se o servidor bloquear.")
        .defaultValue(true)
        .build()
    );

    final Setting<Boolean> placeThroughWall = sgGeneral.add(new BoolSetting.Builder()
        .name("place-through-wall")
        .description("Permite colocar em faces que você não está vendo.")
        .defaultValue(true)
        .build()
    );

    final Setting<Boolean> swing = sgGeneral.add(new BoolSetting.Builder()
        .name("swing")
        .description("Balança a mão ao colocar.")
        .defaultValue(false)
        .build()
    );

    final Setting<Boolean> returnSlot = sgGeneral.add(new BoolSetting.Builder()
        .name("return-slot")
        .description("Volta para o slot anterior depois de colocar.")
        .defaultValue(false)
        .build()
    );

    final Setting<Boolean> rotate = sgGeneral.add(new BoolSetting.Builder()
        .name("rotate")
        .description("Olha para o bloco que está sendo colocado.")
        .defaultValue(false)
        .build()
    );

    final Setting<Boolean> clientSideRotation = sgGeneral.add(new BoolSetting.Builder()
        .name("client-side-rotation")
        .description("Faz a rotação só do lado do cliente.")
        .defaultValue(false)
        .visible(rotate::get)
        .build()
    );

    final Setting<PlaceOrder> placeOrder = sgGeneral.add(new EnumSetting.Builder<PlaceOrder>()
        .name("sorting-mode")
        .description("Quais blocos ao alcance colocar primeiro.")
        .defaultValue(PlaceOrder.Nearest)
        .build()
    );

    private final Setting<Boolean> dirtAsGrass = sgGeneral.add(new BoolSetting.Builder()
        .name("dirt-as-grass")
        .description("Usa terra no lugar de grama. A cor no mapa é diferente até a grama se espalhar.")
        .defaultValue(false)
        .onChanged(v -> reload())
        .build()
    );

    private final Setting<Boolean> breakWrong = sgGeneral.add(new BoolSetting.Builder()
        .name("break-wrong-blocks")
        .description("Quebra blocos errados que estejam no lugar de um bloco do mapa.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> respectLayers = sgGeneral.add(new BoolSetting.Builder()
        .name("respect-layers")
        .description("Constrói só as camadas visíveis no Litematica.")
        .defaultValue(true)
        .onChanged(v -> reload())
        .build()
    );

    final Setting<Integer> inventoryDelay = sgGeneral.add(new IntSetting.Builder()
        .name("inventory-delay")
        .description("Ticks entre trocas de itens do inventário para a hotbar.")
        .defaultValue(2)
        .range(0, 40)
        .sliderRange(0, 20)
        .build()
    );

    final Setting<Integer> retryDelay = sgGeneral.add(new IntSetting.Builder()
        .name("retry-delay")
        .description("Ticks antes de tentar de novo um bloco que o servidor recusou.")
        .defaultValue(20)
        .range(1, 200)
        .sliderRange(1, 60)
        .build()
    );

    // Movement

    private final Setting<Movement> movement = sgMovement.add(new EnumSetting.Builder<Movement>()
        .name("movement")
        .description("Baritone: anda usando o Baritone. Walk: anda sozinho, sem Baritone. None: você anda.")
        .defaultValue(Movement.Baritone)
        .onChanged(v -> resetNavigator())
        .build()
    );

    private final Setting<BuildOrder> buildOrder = sgMovement.add(new EnumSetting.Builder<BuildOrder>()
        .name("build-order")
        .description("Lines: faixas em zigue-zague. Nearest: sempre o bloco que falta mais próximo.")
        .defaultValue(BuildOrder.Lines)
        .build()
    );

    private final Setting<Integer> lineWidth = sgMovement.add(new IntSetting.Builder()
        .name("line-width")
        .description("Largura de cada faixa.")
        .defaultValue(5)
        .range(1, 16)
        .sliderRange(1, 9)
        .onChanged(v -> reload())
        .build()
    );

    private final Setting<Boolean> sprint = sgMovement.add(new BoolSetting.Builder()
        .name("sprint")
        .description("Corre em trechos longos (só no modo Walk).")
        .defaultValue(true)
        .visible(() -> movement.get() != Movement.None)
        .onChanged(v -> {
            if (this.navigator != null) this.navigator.setSprint(v);
        })
        .build()
    );

    // Restock

    private final Setting<Boolean> restock = sgRestock.add(new BoolSetting.Builder()
        .name("restock")
        .description("Busca blocos nos baús marcados com .mapart chest add.")
        .defaultValue(true)
        .build()
    );

    final Setting<Integer> restockDelay = sgRestock.add(new IntSetting.Builder()
        .name("restock-delay")
        .description("Ticks entre cada pack retirado do baú.")
        .defaultValue(3)
        .range(0, 40)
        .sliderRange(0, 20)
        .build()
    );

    // Rendering

    private final Setting<Boolean> renderBlocks = sgRender.add(new BoolSetting.Builder()
        .name("render-placed-blocks")
        .description("Mostra os blocos colocados.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> fadeTime = sgRender.add(new IntSetting.Builder()
        .name("fade-time")
        .description("Ticks até o destaque sumir.")
        .defaultValue(3)
        .range(1, 1000)
        .sliderRange(1, 20)
        .visible(renderBlocks::get)
        .build()
    );

    private final Setting<SettingColor> color = sgRender.add(new ColorSetting.Builder()
        .name("color")
        .description("Cor dos blocos colocados.")
        .defaultValue(new SettingColor(95, 190, 255))
        .visible(renderBlocks::get)
        .build()
    );

    private final Setting<Boolean> renderTarget = sgRender.add(new BoolSetting.Builder()
        .name("render-target")
        .description("Mostra o próximo bloco e os baús marcados.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> targetColor = sgRender.add(new ColorSetting.Builder()
        .name("target-color")
        .description("Cor do próximo bloco e dos baús.")
        .defaultValue(new SettingColor(255, 170, 60))
        .visible(renderTarget::get)
        .build()
    );

    private final Set<BlockPos> chests = new LinkedHashSet<>();
    private String chestDimension = "";

    private MapartPlan plan;
    private BlockPlacer placer;
    private Restocker restocker;
    private Navigator navigator;

    private int target = -1;
    private long tick, lastProgress, restockBlockedUntil;
    private String lastProblem;
    /** Until which tick to ignore a block, and how many times in a row it failed. */
    private final Map<Integer, Long> unreachable = new HashMap<>();
    private final Map<Integer, Integer> failures = new HashMap<>();
    private boolean placedSinceRetry;
    private final Map<BlockPos, Integer> placedFade = new HashMap<>();

    public MapartBuilder() {
        super(MapartAddon.CATEGORY, "mapart-builder", "Constrói sozinho o mapart selecionado no Litematica.");
    }

    // State

    @Override
    public void onActivate() {
        if (mc.world == null || mc.player == null || !load()) {
            toggle();
            return;
        }

        if (movement.get() == Movement.Baritone && !BaritoneUtils.IS_AVAILABLE) info("Baritone não encontrado, vou andar sem ele.");
        info("%d de %d blocos prontos.", plan.doneCount(), plan.size());
        if (plan.skipped() > 0) warning("%d blocos da schematic não podem ser colocados com item (água, fogo...) e serão ignorados.", plan.skipped());
    }

    @Override
    public void onDeactivate() {
        if (navigator != null) navigator.close();
        navigator = null;
        plan = null;
        placer = null;
        restocker = null;
        placedFade.clear();
    }

    private boolean load() {
        SchematicPlacement placement = PlacementReader.findPlacement();
        if (placement == null) {
            error("Nenhuma schematic selecionada. Carregue o mapart no Litematica e selecione o placement.");
            return false;
        }

        plan = MapartPlan.create(PlacementReader.read(placement, respectLayers.get()), mc.player.getBlockPos(), lineWidth.get(), dirtAsGrass.get(), advanced.get());
        if (plan.size() == 0) {
            error("A schematic não tem nenhum bloco para colocar.");
            return false;
        }

        plan.refreshAll(mc.world);
        placer = new BlockPlacer(this, plan);
        restocker = new Restocker(this, plan);
        unreachable.clear();
        failures.clear();
        target = -1;
        lastProgress = tick;
        restockBlockedUntil = 0;
        lastProblem = null;
        resetNavigator();
        return true;
    }

    private void reload() {
        if (isActive() && plan != null && !load()) toggle();
    }

    private void resetNavigator() {
        if (navigator != null) navigator.close();
        navigator = null;
        if (plan == null || movement.get() == Movement.None) return;
        navigator = new Navigator(movement.get() == Movement.Baritone && BaritoneUtils.IS_AVAILABLE, sprint.get());
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        if (isActive()) toggle();
    }

    // Building

    @EventHandler
    private void onTick(TickEvent.Pre event) {
        if (mc.player == null || mc.world == null || plan == null) return;
        tick++;
        placedFade.values().removeIf(end -> end <= tick);
        plan.sweep(mc.world);

        if (restocker.isActive() && navigator != null) {
            restocker.tick(navigator);
            if (!restocker.isActive()) target = -1;
            return;
        }

        // Let the player eat or use a container.
        if (mc.player.isUsingItem() || mc.player.currentScreenHandler != mc.player.playerScreenHandler) {
            if (navigator != null) navigator.stop();
            lastProgress = tick;
            return;
        }

        if (breakWrong.get() && breakWrongBlock()) {
            if (navigator != null) navigator.stop();
            lastProgress = tick;
            return;
        }

        placer.tick(i -> {
            lastProgress = tick;
            placedSinceRetry = true;
            if (renderBlocks.get()) placedFade.put(plan.pos(i), (int) tick + fadeTime.get());
        });

        updateTarget();
        if (plan != null) moveToTarget();
    }

    private void updateTarget() {
        if (target != -1) plan.refresh(mc.world, target);
        if (target != -1 && !plan.isDone(target) && !isUnreachable(target) && hasItem(target)) return;
        target = -1;

        if (plan.nextMissing(0) == -1) {
            plan.refreshAll(mc.world);
            if (plan.nextMissing(0) == -1) {
                info("Mapart pronto! %d blocos.", plan.size());
                toggle();
            }
            return;
        }

        selectTarget();
    }

    private void selectTarget() {
        Set<Item> inventory = Restocker.countItems().keySet();
        boolean creative = mc.player.isInCreativeMode();
        boolean canRestock = restock.get() && navigator != null && !creative && tick >= restockBlockedUntil;
        boolean lines = buildOrder.get() == BuildOrder.Lines;

        Map<Item, Integer> lacking = new LinkedHashMap<>();
        int wrong = 0, unsupported = 0, waiting = 0;
        int best = -1;
        double bestDistance = Double.MAX_VALUE;

        for (int i = plan.nextMissing(0); i != -1; i = plan.nextMissing(i + 1)) {
            BlockPos pos = plan.pos(i);
            boolean loaded = MapartPlan.isLoaded(mc.world, pos);
            // May have been placed this very tick.
            plan.refresh(mc.world, i);
            if (plan.isDone(i)) continue;

            if (loaded && !mc.world.getBlockState(pos).isReplaceable()) {
                if (!breakWrong.get() || !BlockUtils.canBreak(pos)) {
                    wrong++;
                    continue;
                }
            } else if (!creative && !inventory.contains(plan.item(i))) {
                // Following the lines, a missing color sends us to the chests before leaving a hole behind.
                if (lines && canRestock && restocker.canSupply(plan.item(i)) && startRestock()) return;
                lacking.merge(plan.item(i), 1, Integer::sum);
                continue;
            } else if (loaded && !placer.isSupported(i)) {
                unsupported++;
                continue;
            }

            if (isUnreachable(i)) {
                waiting++;
                continue;
            }

            if (lines) {
                best = i;
                break;
            }
            double distance = pos.getSquaredDistance(mc.player.getEntityPos());
            if (distance < bestDistance) {
                best = i;
                bestDistance = distance;
            }
        }

        if (best != -1) {
            target = best;
            lastProgress = tick;
            lastProblem = null;
            return;
        }

        if (waiting > 0 && placedSinceRetry) {
            // The blocks placed meanwhile may have opened a way to the ones that failed.
            placedSinceRetry = false;
            unreachable.clear();
            failures.clear();
            return;
        }

        if (navigator != null) navigator.stop();
        if (canRestock && lacking.keySet().stream().anyMatch(restocker::canSupply) && startRestock()) return;

        if (!lacking.isEmpty()) problem("Faltam materiais: " + describe(lacking) + ". Continuo assim que você pegar mais.");
        else if (waiting > 0) problem("Não consigo chegar em " + waiting + " blocos. Vou continuar tentando.");
        else if (unsupported > 0) problem(unsupported + " blocos sem apoio" + (airPlace.get() ? " (areia, carpete...)." : ". Coloque um bloco inicial ou ative air-place."));
        else if (wrong > 0) problem(wrong + " blocos errados no lugar do mapart. Quebre-os ou ative break-wrong-blocks.");
    }

    private boolean startRestock() {
        if (restocker.start()) {
            info("Buscando materiais nos baús.");
            target = -1;
            return true;
        }
        problem("Sem espaço no inventário para buscar materiais.");
        restockBlockedUntil = tick + UNREACHABLE_TICKS;
        return false;
    }

    /** Warns once, not every tick, until something changes. */
    private void problem(String message) {
        // Compare without numbers, they may change while the problem is still the same.
        String key = message.replaceAll("\\d+", "");
        if (key.equals(lastProblem)) return;
        lastProblem = key;
        warning("%s", message);
    }

    private void moveToTarget() {
        if (navigator == null || target == -1 || restocker.isActive()) return;

        BlockPos pos = plan.pos(target);
        // Measured from the middle of the block we stand on, so leave a margin for standing off-center.
        double reach = range.get() - 0.5;

        switch (navigator.tick(pos, reach)) {
            case Moving -> lastProgress = tick;
            case Failed -> markUnreachable();
            case Arrived -> {
                if (mc.player.getBoundingBox().intersects(new Box(pos))) navigator.center();
                // In reach but nothing is being placed: the server or the settings don't allow it.
                if (tick - lastProgress > placeDelay.get() + 3L * retryDelay.get() + 20) markUnreachable();
            }
        }
    }

    private void markUnreachable() {
        // Wait longer each time, so that a few impossible blocks can't keep us from trying the others.
        int count = Math.min(failures.merge(target, 1, Integer::sum), 5);
        unreachable.put(target, tick + ((long) UNREACHABLE_TICKS << (count - 1)));
        target = -1;
    }

    private boolean isUnreachable(int i) {
        Long until = unreachable.get(i);
        if (until == null) return false;
        if (until > tick) return true;
        unreachable.remove(i);
        return false;
    }

    private boolean hasItem(int i) {
        if (mc.player.isInCreativeMode()) return true;
        BlockPos pos = plan.pos(i);
        if (breakWrong.get() && !mc.world.getBlockState(pos).isReplaceable()) return true;
        return Restocker.countItems().containsKey(plan.item(i));
    }

    private boolean breakWrongBlock() {
        Vec3d eye = mc.player.getEyePos();
        double r = range.get();
        for (BlockPos pos : BlockPos.iterate(BlockPos.ofFloored(eye.subtract(r)), BlockPos.ofFloored(eye.add(r)))) {
            int i = plan.indexOf(pos.asLong());
            if (i == -1 || !BlockPlacer.inRange(eye, pos, r)) continue;
            plan.refresh(mc.world, i);
            if (plan.isDone(i) || mc.world.getBlockState(pos).isReplaceable()) continue;
            // Never dig the block we are standing on.
            if (pos.getY() < mc.player.getY() && mc.player.getBoundingBox().offset(0, -1, 0).intersects(new Box(pos))) continue;
            if (BlockUtils.breakBlock(pos.toImmutable(), swing.get())) return true;
        }
        return false;
    }

    @EventHandler
    private void onClipAtLedge(ClipAtLedgeEvent event) {
        if (navigator != null && navigator.shouldClipAtLedge()) event.setClip(true);
    }

    // Used by the command

    public Set<BlockPos> chests() {
        if (mc.world != null && !dimension().equals(chestDimension)) return Set.of();
        return chests;
    }

    /** Adds a container, or removes it when {@code add} is false. Returns whether something changed. */
    public boolean editChest(BlockPos pos, boolean add) {
        if (!dimension().equals(chestDimension)) {
            if (!add) return false;
            chests.clear();
            chestDimension = dimension();
        }
        return add ? chests.add(pos.toImmutable()) : chests.remove(pos);
    }

    public void clearChests() {
        chests.clear();
    }

    private String dimension() {
        return mc.world.getRegistryKey().getValue().toString();
    }

    /** Items still needed, already discounting the inventory. Null when there is no schematic. */
    public Map<Item, Integer> missingMaterials() {
        MapartPlan current = plan;
        if (current == null) {
            SchematicPlacement placement = PlacementReader.findPlacement();
            if (placement == null) return null;
            current = MapartPlan.create(PlacementReader.read(placement, respectLayers.get()), mc.player.getBlockPos(), lineWidth.get(), dirtAsGrass.get(), advanced.get());
            current.refreshAll(mc.world);
        }

        Map<Item, Integer> have = Restocker.countItems();
        Map<Item, Integer> missing = new LinkedHashMap<>();
        current.missingItems().forEach((item, amount) -> {
            int left = amount - have.getOrDefault(item, 0);
            if (left > 0) missing.put(item, left);
        });
        return missing;
    }

    public static String describe(Map<Item, Integer> items) {
        List<String> parts = new ArrayList<>();
        items.entrySet().stream()
            .sorted(Map.Entry.<Item, Integer>comparingByValue().reversed())
            .forEach(e -> parts.add(e.getValue() + "x " + e.getKey().getName().getString()));
        return String.join(", ", parts);
    }

    public String status() {
        if (plan == null) return "parado";
        String state = restocker.isActive() ? "buscando materiais" : target == -1 ? "esperando" : "construindo";
        return "%s, %d/%d blocos (%s)".formatted(state, plan.doneCount(), plan.size(), getInfoString());
    }

    @Override
    public String getInfoString() {
        if (plan == null) return null;
        return "%.1f%%".formatted(100.0 * plan.doneCount() / plan.size());
    }

    // Rendering

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (plan == null) return;

        placedFade.forEach((pos, end) -> {
            Color c = new Color(color.get());
            c.a = (int) (c.a * Math.clamp((double) (end - tick) / fadeTime.get(), 0, 1));
            event.renderer.box(pos, c, c, ShapeMode.Sides, 0);
        });

        if (!renderTarget.get()) return;
        if (target != -1) event.renderer.box(plan.pos(target), targetColor.get(), targetColor.get(), ShapeMode.Lines, 0);
        for (BlockPos pos : chests()) event.renderer.box(pos, targetColor.get(), targetColor.get(), ShapeMode.Lines, 0);
    }

    // Saving

    @Override
    public NbtCompound toTag() {
        NbtCompound tag = super.toTag();
        if (tag == null) return null;
        tag.putLongArray("chests", chests.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putString("chest-dimension", chestDimension);
        return tag;
    }

    @Override
    public Module fromTag(NbtCompound tag) {
        chests.clear();
        tag.getLongArray("chests").ifPresent(array -> {
            for (long pos : array) chests.add(BlockPos.fromLong(pos));
        });
        chestDimension = tag.getString("chest-dimension", "");
        return super.fromTag(tag);
    }
}
