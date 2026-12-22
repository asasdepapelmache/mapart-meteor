package com.mapartmeteor.modules;

import com.mapartmeteor.MapartAddon;
import com.mapartmeteor.gui.StationPicker;
import com.mapartmeteor.gui.StationsScreen;
import com.mapartmeteor.nav.Navigator;
import com.mapartmeteor.nav.PathFinder;
import com.mapartmeteor.plan.MapartPlan;
import com.mapartmeteor.plan.PlacementReader;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import meteordevelopment.meteorclient.events.entity.player.ClipAtLedgeEvent;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.widgets.WWidget;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.pathing.BaritoneUtils;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MapartBuilder extends Module {
    public enum Movement { Baritone, Walk, None }

    public enum Route { Smart, Lines }

    private static final int UNREACHABLE_TICKS = 200;
    /** Pause between searches that found nothing to do. */
    private static final int IDLE_TICKS = 10;
    /** Head for the next block when the ones in range will be placed within this many ticks. */
    private static final int LEAD_TICKS = 5;
    private static final double PICKUP_RADIUS = 6;
    private static final int MAX_AIR_TICKS = 40;
    private static final Color TRASH_COLOR = new Color(255, 80, 80);

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgMovement = settings.createGroup("Movement");
    private final SettingGroup sgRestock = settings.createGroup("Restock");
    private final SettingGroup sgRender = settings.createGroup("Rendering");

    private final Setting<Keybind> pauseKey = sgGeneral.add(new KeybindSetting.Builder()
        .name("pause-key")
        .description("Tecla que pausa e continua a construção, sem desligar o módulo.")
        .action(this::onPauseKey)
        .build()
    );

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

    private final Setting<Route> route = sgMovement.add(new EnumSetting.Builder<Route>()
        .name("route")
        .description("Smart: vai pelo menor caminho, sem deixar buracos para trás. Lines: faixas em zigue-zague.")
        .defaultValue(Route.Smart)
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
        .description("Corre ao andar (só no modo Walk).")
        .defaultValue(true)
        .visible(() -> movement.get() == Movement.Walk)
        .onChanged(v -> updateSprint())
        .build()
    );

    private final Setting<Boolean> sprintJump = sgMovement.add(new BoolSetting.Builder()
        .name("sprint-jump")
        .description("Corre pulando em trechos retos e seguros (só no modo Walk). Gasta mais fome.")
        .defaultValue(true)
        .visible(() -> movement.get() == Movement.Walk && sprint.get())
        .onChanged(v -> updateSprint())
        .build()
    );

    // Restock

    private final Setting<Boolean> restock = sgRestock.add(new BoolSetting.Builder()
        .name("restock")
        .description("Busca blocos nos baús e dupers marcados.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> restockFreeSlots = sgRestock.add(new IntSetting.Builder()
        .name("restock-free-slots")
        .description("Só vai buscar mais quando tiver este tanto de espaço livre. Até lá usa as cores que já tem, pulando as que faltam.")
        .defaultValue(18)
        .range(1, 36)
        .sliderRange(1, 36)
        .visible(restock::get)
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

    final Setting<Integer> stationWait = sgRestock.add(new IntSetting.Builder()
        .name("duper-wait")
        .description("Segundos esperando mais itens num baú ou duper de uma cor só, antes de ir embora com menos.")
        .defaultValue(10)
        .range(0, 600)
        .sliderRange(0, 60)
        .build()
    );

    final Setting<Integer> stationRecheck = sgRestock.add(new IntSetting.Builder()
        .name("duper-recheck")
        .description("Segundos até voltar a um baú ou duper que estava vazio. Enquanto isso usa as outras cores.")
        .defaultValue(30)
        .range(1, 3600)
        .sliderRange(5, 300)
        .build()
    );

    private final Setting<Boolean> pickupItems = sgRestock.add(new BoolSetting.Builder()
        .name("pickup-items")
        .description("Pega do chão os blocos que o mapa precisa, quando estiverem por perto.")
        .defaultValue(true)
        .build()
    );

    final Setting<Boolean> dropUnused = sgRestock.add(new BoolSetting.Builder()
        .name("drop-unused-carpets")
        .description("Joga fora os carpetes do inventário que o mapa não vai mais usar, na lixeira marcada ou num canto longe do caminho.")
        .defaultValue(false)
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
        .description("Mostra o próximo bloco e os lugares marcados.")
        .defaultValue(true)
        .build()
    );

    private final Setting<SettingColor> targetColor = sgRender.add(new ColorSetting.Builder()
        .name("target-color")
        .description("Cor do próximo bloco.")
        .defaultValue(new SettingColor(255, 170, 60))
        .visible(renderTarget::get)
        .build()
    );

    private final Set<Station> stations = new LinkedHashSet<>();
    private String stationDimension = "";
    private BlockPos trash;

    private MapartPlan plan;
    private BlockPlacer placer;
    private Restocker restocker;
    private Disposer disposer;
    private boolean paused;
    private int airTicks;
    private Navigator navigator;

    private int target = -1;
    private List<BlockPos> targetPath;
    /** Last index we have material for. Going further would use up blocks reserved for the ones before it. */
    private int limit;
    private Set<Item> neededItems = Set.of(), inventory = Set.of();
    private ItemEntity pickup;
    private long pickupSince;
    private long tick, lastProgress, restockBlockedUntil, nextSearch, nextEarlySearch;
    private String lastProblem;
    /** Until which tick to ignore a block, and how many times in a row it failed. */
    private final Map<Integer, Long> unreachable = new HashMap<>();
    private final Map<Integer, Integer> failures = new HashMap<>();
    private final Set<Integer> ignoredItems = new HashSet<>();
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
        disposer = null;
        paused = false;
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
        disposer = new Disposer(this, plan);
        unreachable.clear();
        failures.clear();
        target = -1;
        limit = -1;
        pickup = null;
        ignoredItems.clear();
        lastProgress = tick;
        restockBlockedUntil = nextSearch = nextEarlySearch = 0;
        lastProblem = null;
        resetNavigator();
        if (navigator != null && !paused) disposer.start(tick);
        return true;
    }

    private void onPauseKey() {
        // The key also arrives while typing in the chat or in other screens. Our own chests are fine.
        if (mc.currentScreen == null || restocker != null && restocker.isActive() && mc.currentScreen instanceof HandledScreen) setPaused(!paused);
    }

    public boolean isPaused() {
        return paused;
    }

    public void setPaused(boolean value) {
        if (plan == null || paused == value) return;
        paused = value;

        if (paused) {
            if (restocker.isActive() && mc.player.currentScreenHandler != mc.player.playerScreenHandler) mc.player.closeHandledScreen();
            info("Pausado.");
        } else {
            // The user may have moved, or changed the inventory or the map.
            restocker.cancel();
            plan.refreshAll(mc.world);
            unreachable.clear();
            failures.clear();
            target = -1;
            limit = -1;
            pickup = null;
            lastProgress = tick;
            restockBlockedUntil = nextSearch = nextEarlySearch = 0;
            lastProblem = null;
            info("Continuando.");
        }
    }

    private void reload() {
        if (isActive() && plan != null && !load()) toggle();
    }

    private void resetNavigator() {
        if (navigator != null) navigator.close();
        navigator = null;
        if (plan == null || movement.get() == Movement.None) return;
        navigator = new Navigator(movement.get() == Movement.Baritone && BaritoneUtils.IS_AVAILABLE, sprint.get(), sprintJump.get());
    }

    private void updateSprint() {
        if (navigator != null) navigator.setSprint(sprint.get(), sprintJump.get());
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

        boolean jumping = navigator != null && navigator.finishJump();
        if (paused) {
            if (navigator != null && !jumping) navigator.stop();
            return;
        }

        if (StationPicker.isActive()) {
            if (navigator != null && !jumping) navigator.stop();
            return;
        }

        if (!jumping && restocker.isActive() && navigator != null) {
            restocker.tick(navigator);
            if (!restocker.isActive()) {
                target = -1;
                limit = findLimit();
            }
            return;
        }
        restocker.idle();

        if (!jumping && disposer.isActive() && navigator != null) {
            disposer.tick(navigator);
            lastProgress = tick;
            return;
        }

        // Let the player eat or use a container.
        if (mc.player.isUsingItem() || mc.player.currentScreenHandler != mc.player.playerScreenHandler) {
            if (navigator != null && !jumping) navigator.stop();
            lastProgress = tick;
            return;
        }

        if (breakWrong.get() && breakWrongBlock()) {
            if (navigator != null && !jumping) navigator.stop();
            lastProgress = tick;
            return;
        }

        if (jumping && (restocker.isActive() || disposer.isActive())) return;
        placer.tick(navigator == null ? Integer.MAX_VALUE : limit, i -> {
            lastProgress = tick;
            placedSinceRetry = true;
            if (renderBlocks.get()) placedFade.put(plan.pos(i), (int) tick + fadeTime.get());
        });

        // In the air there is no telling what can be reached. Not when flying though, that never ends.
        airTicks = mc.player.isOnGround() ? 0 : airTicks + 1;
        if (jumping) return;
        updateTarget();
        if (plan == null || navigator == null || restocker.isActive()) return;
        if (!pickUpItems()) moveToTarget();
    }

    private void updateTarget() {
        inventory = Restocker.countItems().keySet();
        if (target != -1) plan.refresh(mc.world, target);
        boolean leaveEarly = canLeaveEarly();
        if (target != -1 && !plan.isDone(target) && !isUnreachable(target) && hasItem(target) && !(leaveEarly && isInRange(target))) return;

        if (plan.nextMissing(0) == -1) {
            plan.refreshAll(mc.world);
            if (plan.nextMissing(0) == -1) {
                info("Mapart pronto! %d blocos.", plan.size());
                toggle();
            }
            return;
        }

        if (navigator == null || tick < nextSearch) return;
        // Already walking and in the air: keep going, there is nothing to decide until landing.
        BlockPos feet = mc.player.isOnGround() ? PathFinder.feetOf(mc.world, mc.player) : null;
        if (feet == null && airTicks > 0 && airTicks < MAX_AIR_TICKS) return;

        target = -1;
        targetPath = null;
        if (route.get() == Route.Smart && feet != null) {
            SmartRoute.Choice choice = leaveEarly ? findSmart(feet, true) : null;
            if (choice == null) {
                nextEarlySearch = tick + IDLE_TICKS;
                choice = findSmart(feet, false);
            }
            if (choice != null) setTarget(choice.target(), choice.path());
        }
        if (target == -1) selectTarget();
        if (target == -1) nextSearch = tick + IDLE_TICKS;
    }

    /** The blocks in range are almost done, so the walk to the next ones can start before the last is placed. */
    private boolean canLeaveEarly() {
        return route.get() == Route.Smart && navigator != null && tick >= nextEarlySearch && placer.ticksToFinish() <= LEAD_TICKS;
    }

    private SmartRoute.Choice findSmart(BlockPos feet, boolean skipInRange) {
        return SmartRoute.find(mc.world, plan, feet, reach(), limit, i -> !(skipInRange && isInRange(i)) && canBuild(i));
    }

    private boolean canBuild(int i) {
        if (isUnreachable(i) || !hasItem(i)) return false;
        BlockPos pos = plan.pos(i);
        if (!MapartPlan.isLoaded(mc.world, pos)) return true;
        return isWrong(pos) ? breakWrong.get() && BlockUtils.canBreak(pos) : placer.isSupported(i);
    }

    private boolean isWrong(BlockPos pos) {
        return !mc.world.getBlockState(pos).isReplaceable();
    }

    private boolean isInRange(int i) {
        return BlockPlacer.inRange(mc.player.getEyePos(), plan.pos(i), range.get() - 0.3);
    }

    /** Measured from the middle of the block we stand on, so it leaves a margin for standing off-center. */
    private double reach() {
        return range.get() - 0.5;
    }

    private void setTarget(int i, List<BlockPos> path) {
        target = i;
        targetPath = path;
        lastProgress = tick;
        lastProblem = null;
    }

    /** Follows the build order, and decides what to do when there is nothing left to place. */
    private void selectTarget() {
        Map<Item, Integer> lacking = new LinkedHashMap<>();
        int wrong = 0, unsupported = 0, waiting = 0;
        // With the smart route we only get here when nothing can be walked to, except for places too far to search.
        int nearby = route.get() == Route.Smart ? 32 : 0;

        for (int i = plan.nextMissing(0); i != -1; i = plan.nextMissing(i + 1)) {
            BlockPos pos = plan.pos(i);
            // May have been placed this very tick.
            plan.refresh(mc.world, i);
            if (plan.isDone(i)) continue;

            if (i <= limit && canBuild(i)) {
                if (nearby == 0 || !pos.isWithinDistance(mc.player.getEntityPos(), nearby)) {
                    setTarget(i, null);
                    return;
                }
                waiting++;
            } else if (MapartPlan.isLoaded(mc.world, pos) && isWrong(pos)) wrong++;
            else if (!hasItem(i)) lacking.merge(plan.item(i), 1, Integer::sum);
            else if (isUnreachable(i)) waiting++;
            else if (i <= limit) unsupported++;
        }

        // Everything we had material for is done. See how far what is left in the inventory goes.
        int newLimit = findLimit();
        if (newLimit > limit) {
            limit = newLimit;
            return;
        }

        if (waiting > 0 && placedSinceRetry) {
            // The blocks placed meanwhile may have opened a way to the ones that failed.
            placedSinceRetry = false;
            unreachable.clear();
            failures.clear();
            return;
        }

        navigator.stop();
        boolean canFetch = restock.get() && tick >= restockBlockedUntil && !mc.player.isInCreativeMode()
            && (newLimit < plan.size() || lacking.keySet().stream().anyMatch(restocker::canSupply));
        if (canFetch && startRestock()) return;

        if (!lacking.isEmpty()) problem("Faltam materiais: " + describe(lacking) + ". Continuo assim que tiver mais.");
        else if (waiting > 0) problem("Não consigo chegar em " + waiting + " blocos. Vou continuar tentando.");
        else if (unsupported > 0) problem(unsupported + " blocos sem apoio" + (airPlace.get() ? " (areia, carpete...)." : ". Coloque um bloco inicial ou ative air-place."));
        else if (wrong > 0) problem(wrong + " blocos errados no lugar do mapart. Quebre-os ou ative break-wrong-blocks.");
    }

    /**
     * How far in the build order to go before the next trip. Blocks placed out of order past this point would take
     * the material of earlier ones. When a color runs out while the inventory is still full of others, those are
     * used first, leaving holes for the next trip: there would be no room to bring much back anyway.
     */
    private int findLimit() {
        if (mc.player.isInCreativeMode() || !restock.get() || tick < restockBlockedUntil) return plan.size();

        Map<Item, Integer> have = Restocker.countItems();
        Map<Item, Boolean> supply = new HashMap<>();
        int free = Restocker.countFreeSlots();
        int useful = 0;
        for (var entry : plan.missingItems().entrySet()) useful += Math.min(entry.getValue(), have.getOrDefault(entry.getKey(), 0));

        for (int i = plan.nextMissing(0); i != -1; i = plan.nextMissing(i + 1)) {
            Item item = plan.item(i);
            int left = have.getOrDefault(item, 0);
            if (left > 0) {
                have.put(item, left - 1);
                useful--;
                if ((left - 1) % item.getMaxCount() == 0) free++;
            } else if ((useful == 0 || free >= restockFreeSlots.get()) && supply.computeIfAbsent(item, restocker::canSupply)) {
                return i - 1;
            }
        }
        return plan.size();
    }

    private boolean startRestock() {
        // Make room first, the trip continues afterwards.
        if (disposer.start(tick)) {
            target = -1;
            return true;
        }
        if (restocker.start()) {
            info("Buscando materiais.");
            target = -1;
            return true;
        }
        restockBlockedUntil = tick + UNREACHABLE_TICKS;
        problem(Restocker.countFreeSlots() == 0 ? "Sem espaço no inventário para buscar materiais." : "Os baús e dupers não têm o que falta agora.");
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

    /** Walks to dropped blocks the map needs. Returns whether it is doing so. */
    private boolean pickUpItems() {
        if (!pickupItems.get()) return false;
        if (tick % 20 == 0) neededItems = findNeededItems();

        if (pickup == null || pickup.isRemoved() || !wantsItem(pickup)) {
            pickup = tick % 5 == 0 ? Restocker.nearestItem(mc.player.getEntityPos(), PICKUP_RADIUS, this::wantsItem) : null;
            if (pickup == null) return false;
            pickupSince = tick;
        }

        Navigator.Status status = navigator.tick(new PathFinder.Stand(pickup.getBlockPos()));
        // Give up on items that are out of reach, or that another player or a hopper keeps away from us.
        if (status == Navigator.Status.Failed || tick - pickupSince > UNREACHABLE_TICKS) {
            ignoredItems.add(pickup.getId());
            pickup = null;
        }
        lastProgress = tick;
        return true;
    }

    private boolean wantsItem(ItemEntity entity) {
        return entity.isOnGround() && !ignoredItems.contains(entity.getId())
            && neededItems.contains(entity.getStack().getItem()) && Restocker.hasRoomFor(entity.getStack());
    }

    /** Items the inventory doesn't have enough of to finish the map. */
    private Set<Item> findNeededItems() {
        Map<Item, Integer> have = Restocker.countItems();
        Set<Item> items = new HashSet<>();
        plan.missingItems().forEach((item, amount) -> {
            if (have.getOrDefault(item, 0) < amount) items.add(item);
        });
        return items;
    }

    private void moveToTarget() {
        if (target == -1) return;

        BlockPos pos = plan.pos(target);
        switch (navigator.tick(new PathFinder.Reach(pos, reach()), targetPath)) {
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
        return inventory.contains(plan.item(i));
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

    // Stations

    /** Places to get blocks from in the current dimension. */
    public Set<Station> stations() {
        return mc.world != null && dimension().equals(stationDimension) ? stations : Set.of();
    }

    /** The stations of one item, or the ones for any block when it is null. */
    public List<Station> stationsFor(Item item) {
        return stations().stream().filter(s -> s.item() == item).toList();
    }

    public void addStation(Station station) {
        if (!dimension().equals(stationDimension)) {
            stations.clear();
            trash = null;
            stationDimension = dimension();
        }
        stations.add(station);
        nextSearch = 0;
    }

    public void removeStation(Station station) {
        stations.remove(station);
    }

    public void clearStations() {
        stations.clear();
        trash = null;
    }

    /** Where to throw unused carpets, or null to let the bot choose. */
    public BlockPos trash() {
        return mc.world != null && dimension().equals(stationDimension) ? trash : null;
    }

    public void setTrash(BlockPos pos) {
        if (pos != null && !dimension().equals(stationDimension)) {
            stations.clear();
            stationDimension = dimension();
        }
        trash = pos;
        if (pos != null) dropUnused.set(true);
    }

    public boolean dropUnused() {
        return dropUnused.get();
    }

    public void setDropUnused(boolean value) {
        dropUnused.set(value);
    }

    private String dimension() {
        return mc.world.getRegistryKey().getValue().toString();
    }

    @Override
    public WWidget getWidget(GuiTheme theme) {
        WButton button = theme.button("Configurar baús e dupers por cor");
        button.action = () -> mc.setScreen(new StationsScreen(theme, this));
        return button;
    }

    // Materials

    public boolean hasSchematic() {
        return plan != null || PlacementReader.findPlacement() != null;
    }

    /** The plan being built, or a new one for the selected schematic. Null when there is none. */
    private MapartPlan currentPlan() {
        if (plan != null) return plan;
        SchematicPlacement placement = PlacementReader.findPlacement();
        if (placement == null) return null;
        MapartPlan current = MapartPlan.create(PlacementReader.read(placement, respectLayers.get()), mc.player.getBlockPos(), lineWidth.get(), dirtAsGrass.get(), advanced.get());
        current.refreshAll(mc.world);
        return current;
    }

    /** Blocks left to place by item, most used first, plus finished colors and items that have a station. */
    public Map<Item, Integer> neededItems() {
        Map<Item, Integer> items = new LinkedHashMap<>();
        MapartPlan current = currentPlan();
        if (current != null) {
            current.missingItems().entrySet().stream()
                .sorted(Map.Entry.<Item, Integer>comparingByValue().reversed())
                .forEach(e -> items.put(e.getKey(), e.getValue()));
            for (Item item : current.allItems()) items.putIfAbsent(item, 0);
        } else {
            for (Item item : Registries.ITEM) {
                if (Registries.ITEM.getId(item).getPath().endsWith("_carpet") && item != Items.MOSS_CARPET && item != Items.PALE_MOSS_CARPET) items.put(item, 0);
            }
        }
        for (Station station : stations()) {
            if (station.item() != null) items.putIfAbsent(station.item(), 0);
        }
        return items;
    }

    /** Items still to be gathered, already discounting the inventory. Null when there is no schematic. */
    public Map<Item, Integer> missingMaterials() {
        MapartPlan current = currentPlan();
        if (current == null) return null;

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
        String state = paused ? "pausado" : disposer.isActive() ? "jogando fora o que sobra" : restocker.isActive() ? "buscando em " + restocker.station().label() : target == -1 ? "esperando" : "construindo";
        return "%s, %d/%d blocos (%s)".formatted(state, plan.doneCount(), plan.size(), getInfoString());
    }

    @Override
    public String getInfoString() {
        if (plan == null) return null;
        return (paused ? "pausado " : "") + "%.1f%%".formatted(100.0 * plan.doneCount() / plan.size());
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
        renderStations(event);
    }

    public void renderStations(Render3DEvent event) {
        for (Station station : stations()) {
            Color line = new Color(station.color()).a(255);
            event.renderer.box(station.pos(), new Color(line).a(40), line, ShapeMode.Both, 0);
        }
        if (trash() != null) event.renderer.box(trash, TRASH_COLOR, TRASH_COLOR, ShapeMode.Lines, 0);
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (plan != null && renderTarget.get()) renderStationNames();
    }

    public void renderStationNames() {
        for (Station station : stations()) renderName(station.pos(), station.label());
        if (trash() != null) renderName(trash, "Lixeira");
    }

    private static void renderName(BlockPos block, String name) {
        Vec3d top = Vec3d.ofCenter(block).add(0, 0.8, 0);
        Vector3d pos = new Vector3d(top.x, top.y, top.z);
        if (!NametagUtils.to2D(pos, 1)) return;
        TextRenderer text = TextRenderer.get();
        NametagUtils.begin(pos);
        text.begin(1, false, true);
        text.render(name, -text.getWidth(name, true) / 2, -text.getHeight(true), Color.WHITE, true);
        text.end();
        NametagUtils.end();
    }

    // Saving

    @Override
    public NbtCompound toTag() {
        NbtCompound tag = super.toTag();
        if (tag == null) return null;
        NbtList list = new NbtList();
        for (Station station : stations) {
            NbtCompound entry = new NbtCompound();
            entry.putLong("pos", station.pos().asLong());
            if (station.item() != null) entry.putString("item", Registries.ITEM.getId(station.item()).toString());
            entry.putBoolean("ground", station.ground());
            list.add(entry);
        }
        tag.put("stations", list);
        tag.putString("station-dimension", stationDimension);
        if (trash != null) tag.putLong("trash", trash.asLong());
        return tag;
    }

    @Override
    public Module fromTag(NbtCompound tag) {
        stations.clear();
        for (NbtCompound entry : tag.getListOrEmpty("stations").streamCompounds().toList()) {
            String id = entry.getString("item", "");
            Item item = id.isEmpty() ? null : Registries.ITEM.get(Identifier.of(id));
            if (item == Items.AIR) continue;
            stations.add(new Station(BlockPos.fromLong(entry.getLong("pos", 0)), item, entry.getBoolean("ground", false)));
        }
        trash = tag.getLong("trash").map(BlockPos::fromLong).orElse(null);
        // Saved by version 0.1.0
        tag.getLongArray("chests").ifPresent(array -> {
            for (long pos : array) stations.add(new Station(BlockPos.fromLong(pos), null, false));
        });
        stationDimension = tag.getString("station-dimension", tag.getString("chest-dimension", ""));
        return super.fromTag(tag);
    }
}
