package com.mapartmeteor.test;

import com.mapartmeteor.modules.MapartBuilder;
import com.mapartmeteor.plan.PlacementReader;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.schematic.LitematicaSchematic;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.litematica.selection.AreaSelection;
import fi.dy.masa.litematica.selection.Box;
import fi.dy.masa.litematica.world.SchematicWorldHandler;
import meteordevelopment.meteorclient.pathing.BaritoneUtils;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.PillarBlock;
import net.minecraft.registry.Registries;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/** Builds small maps in a survival world, floating in the air, taking the blocks from chests. */
public class MapartGameTest implements FabricClientGameTest {
    private static final int SIZE = 16;
    private static final int Y = -40;
    private static final int TIMEOUT = 1600;

    private final StringBuilder failures = new StringBuilder();
    private int count;

    @Override
    public void runTest(ClientGameTestContext context) {
        try (TestSingleplayerContext game = context.worldBuilder().create()) {
            game.getClientWorld().waitForChunksDownload();
            game.getServer().runCommand("gamemode survival @a");
            game.getServer().runCommand("difficulty peaceful");

            checkTransforms(context);

            BlockState[] solid = {
                Blocks.WHITE_WOOL.getDefaultState(), Blocks.RED_WOOL.getDefaultState(), Blocks.STONE.getDefaultState(),
                Blocks.OAK_LOG.getDefaultState().with(PillarBlock.AXIS, Direction.Axis.X)
            };
            BlockState[] carpet = {Blocks.WHITE_CARPET.getDefaultState(), Blocks.BLACK_CARPET.getDefaultState()};

            String[] movements = BaritoneUtils.IS_AVAILABLE ? new String[] {"Walk", "Baritone"} : new String[] {"Baritone"};
            for (String movement : movements) {
                build(context, game, movement + " flat", movement, true, false, flat(solid));
                build(context, game, movement + " stairs", movement, true, false, stairs(solid));
                build(context, game, movement + " no-air-place", movement, false, true, flat(new BlockState[] {solid[0], solid[1]}));
                build(context, game, movement + " carpet", movement, false, false, carpet(carpet));
            }
        }
        // Closing the window stops the run without an error, so its absence means the run was incomplete.
        System.out.println("[MAPART-TEST] FINISHED " + (failures.isEmpty() ? "all passed" : "with failures"));
        if (!failures.isEmpty()) throw new AssertionError(failures.toString());
    }

    private static Map<BlockPos, BlockState> flat(BlockState[] palette) {
        Random random = new Random(1);
        Map<BlockPos, BlockState> map = new LinkedHashMap<>();
        for (int x = 0; x < SIZE; x++) for (int z = 0; z < SIZE; z++) map.put(new BlockPos(x, 0, z), palette[random.nextInt(palette.length)]);
        return map;
    }

    /** Each column goes up and down on its own, like a real staircased map. */
    private static Map<BlockPos, BlockState> stairs(BlockState[] palette) {
        Random random = new Random(2);
        Map<BlockPos, BlockState> map = new LinkedHashMap<>();
        for (int x = 0; x < SIZE; x++) {
            int y = 3;
            for (int z = 0; z < SIZE; z++) {
                map.put(new BlockPos(x, y, z), palette[random.nextInt(palette.length)]);
                y = Math.clamp(y + random.nextInt(3) - 1, 0, 6);
            }
        }
        return map;
    }

    private static Map<BlockPos, BlockState> carpet(BlockState[] palette) {
        Map<BlockPos, BlockState> map = flat(palette);
        flat(new BlockState[] {Blocks.STONE.getDefaultState()}).forEach((pos, state) -> map.put(pos.down(), state));
        return map;
    }

    private static SchematicPlacement place(Map<BlockPos, BlockState> map, BlockPos origin) {
        AreaSelection area = new AreaSelection();
        area.addSubRegionBox(new Box(BlockPos.ORIGIN, new BlockPos(SIZE - 1, 7, SIZE - 1), "map"), true);
        area.setExplicitOrigin(BlockPos.ORIGIN);
        LitematicaSchematic schematic = LitematicaSchematic.createEmptySchematic(area, "test");
        // One layer up, the carpet map has blocks at y = -1.
        map.forEach((pos, state) -> schematic.getSubRegionContainer("map").set(pos.getX(), pos.getY() + 1, pos.getZ(), state));

        var manager = DataManager.getSchematicPlacementManager();
        manager.clear();
        SchematicPlacement placement = SchematicPlacement.createFor(schematic, origin.down(), "test", true, true);
        manager.addSchematicPlacement(placement, false);
        manager.setSelectedSchematicPlacement(placement);
        return placement;
    }

    /** Our copy of the schematic has to match what Litematica itself shows, for every rotation and mirror. */
    private void checkTransforms(ClientGameTestContext context) {
        Map<BlockPos, BlockState> map = new HashMap<>();
        map.put(new BlockPos(0, 0, 0), Blocks.STONE.getDefaultState());
        map.put(new BlockPos(5, 0, 2), Blocks.OAK_LOG.getDefaultState().with(PillarBlock.AXIS, Direction.Axis.X));
        map.put(new BlockPos(1, 3, 9), Blocks.WHITE_WOOL.getDefaultState());

        for (BlockRotation rotation : BlockRotation.values()) {
            for (BlockMirror mirror : BlockMirror.values()) {
                context.runOnClient(mc -> {
                    SchematicPlacement placement = place(map, mc.player.getBlockPos().up(5));
                    placement.setRotation(rotation, null);
                    placement.setMirror(mirror, null);
                });
                // Litematica rebuilds its schematic world in the background, and may have read the placement between the
                // two changes above. Ask for a rebuild now and then, or it would keep the outdated chunk.
                boolean ok = false;
                for (int i = 0; i < 40 && !ok; i++) {
                    if (i % 10 == 0) context.runOnClient(mc -> DataManager.getSchematicPlacementManager().markChunksForRebuild(PlacementReader.findPlacement()));
                    context.waitTicks(5);
                    ok = context.computeOnClient(mc -> {
                        var blocks = PlacementReader.read(PlacementReader.findPlacement(), true);
                        return blocks.size() == map.size() && blocks.long2ObjectEntrySet().stream().allMatch(e ->
                            SchematicWorldHandler.getSchematicWorld().getBlockState(BlockPos.fromLong(e.getLongKey())) == e.getValue());
                    });
                }
                report("transform " + rotation + "/" + mirror, ok, "compared with Litematica");
            }
        }
    }

    private void build(ClientGameTestContext context, TestSingleplayerContext game, String name, String movement, boolean airPlace, boolean rotate, Map<BlockPos, BlockState> map) {
        String only = System.getProperty("mapart.only", "");
        if (!name.contains(only)) return;

        BlockPos origin = new BlockPos(30 * count++, Y, 0);
        int x = origin.getX();
        int startY = map.containsKey(new BlockPos(0, -1, 0)) ? Y - 1 : map.keySet().stream().filter(p -> p.getX() == 0 && p.getZ() == 0).findFirst().orElseThrow().getY() + Y;

        var server = game.getServer();
        server.runCommand("clear @a");
        server.runCommand("fill %d %d 0 %d %d 3 minecraft:cobblestone".formatted(x - 5, startY, x - 1, startY));
        server.runCommand("setblock %d %d 0 minecraft:chest".formatted(x - 5, startY + 1));
        server.runCommand("setblock %d %d 2 minecraft:barrel".formatted(x - 5, startY + 1));
        server.runCommand("tp @a %d.5 %d 1.5 -90 0".formatted(x - 2, startY + 1));

        Map<String, Integer> items = new LinkedHashMap<>();
        map.values().forEach(s -> items.merge(Registries.ITEM.getId(s.getBlock().asItem()).toString(), 1, Integer::sum));
        int slot = 0;
        for (var item : items.entrySet()) {
            for (int left = item.getValue(); left > 0; left -= 64, slot++) {
                server.runCommand("item replace block %d %d %d container.%d with %s %d".formatted(x - 5, startY + 1, slot % 2 * 2, slot / 2, item.getKey(), Math.min(left, 64)));
            }
        }
        context.waitTicks(20);
        game.getClientWorld().waitForChunksDownload();

        MapartBuilder module = context.computeOnClient(mc -> {
            place(map, origin);
            MapartBuilder m = Modules.get().get(MapartBuilder.class);
            m.settings.get("movement").parse(movement);
            m.settings.get("air-place").parse(String.valueOf(airPlace));
            m.settings.get("rotate").parse(String.valueOf(rotate));
            m.settings.get("printing-delay").parse("0");
            m.settings.get("blocks/tick").parse("2");
            m.clearChests();
            m.editChest(new BlockPos(x - 5, startY + 1, 0), true);
            m.editChest(new BlockPos(x - 5, startY + 1, 2), true);
            m.toggle();
            return m;
        });

        int ticks = 0;
        boolean fell = false;
        while (ticks < TIMEOUT && !fell && context.computeOnClient(mc -> module.isActive())) {
            context.waitTicks(5);
            ticks += 5;
            if (ticks % 100 == 0) {
                int now = ticks;
                context.runOnClient(mc -> System.out.println("[MAPART-TEST] " + name + " t=" + now + " " + module.status() + " at " + mc.player.getEntityPos()));
            }
            fell = context.computeOnClient(mc -> mc.player.getY() < Y - 4);
        }
        String status = context.computeOnClient(mc -> module.status() + " at " + mc.player.getEntityPos() + " inventory " + mc.player.getInventory().getMainStacks().stream().filter(s -> !s.isEmpty()).toList());
        context.runOnClient(mc -> {
            if (module.isActive()) module.toggle();
        });
        context.takeScreenshot(name.replace(' ', '-'));

        int wrong = server.computeOnServer(s -> (int) map.entrySet().stream().filter(e -> s.getOverworld().getBlockState(e.getKey().add(origin)) != e.getValue()).count());
        report(name, wrong == 0 && !fell, "%d ticks, %d wrong, fell=%s, %s".formatted(ticks, wrong, fell, status));
    }

    private void report(String name, boolean ok, String details) {
        System.out.println("[MAPART-TEST] " + (ok ? "PASS " : "FAIL ") + name + ": " + details);
        if (!ok) failures.append(name).append(": ").append(details).append('\n');
    }
}
