package com.mapartmeteor.gui;

import com.mapartmeteor.modules.MapartBuilder;
import com.mapartmeteor.modules.Station;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.meteor.MouseClickEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.gui.GuiThemes;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.renderer.text.TextRenderer;
import meteordevelopment.meteorclient.utils.misc.input.KeyAction;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Lets the user click on a chest or on the floor to say where each color comes from. */
public final class StationPicker {
    private static final double DISTANCE = 64;
    private static final Color BACKGROUND = new Color(20, 20, 20, 190);
    private static final Color ORANGE = new Color(255, 170, 60), GREEN = new Color(110, 220, 110), RED = new Color(255, 120, 100);
    private static StationPicker active;

    private final MapartBuilder module;
    private final List<Item> items;
    /** Marking where to throw things away, not where to get them. */
    private final boolean trash;
    private int current;

    private StationPicker(MapartBuilder module, List<Item> items, boolean trash) {
        this.module = module;
        this.items = items;
        this.trash = trash;
    }

    public static boolean isActive() {
        return active != null;
    }

    /** Asks for the place of each item, one after another. A null item is a chest with any block. */
    public static void start(MapartBuilder module, List<Item> items) {
        if (!items.isEmpty()) start(new StationPicker(module, new ArrayList<>(items), false));
    }

    /** Asks where to throw unused carpets. */
    public static void startTrash(MapartBuilder module) {
        List<Item> items = new ArrayList<>();
        items.add(null);
        start(new StationPicker(module, items, true));
    }

    private static void start(StationPicker picker) {
        stop();
        active = picker;
        MeteorClient.EVENT_BUS.subscribe(active);
        mc.setScreen(null);
    }

    private static void stop() {
        if (active == null) return;
        MeteorClient.EVENT_BUS.unsubscribe(active);
        active = null;
    }

    private Item item() {
        return items.get(current);
    }

    private void next() {
        if (++current < items.size()) return;
        stop();
        mc.setScreen(new StationsScreen(GuiThemes.get(), module));
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        // Escape or any other screen cancels.
        if (mc.world == null || mc.currentScreen != null) {
            stop();
        }
    }

    private void drawInstructions() {
        String name = trash ? "LIXEIRA" : item() == null ? "QUALQUER BLOCO" : item().getName().getString();
        String progress = items.size() > 1 ? " (" + (current + 1) + "/" + items.size() + ")" : "";
        Station station = lookedAt();
        String where = station == null ? trash ? "mire no chão, longe do caminho" : "mire num baú ou no chão" : trash ? "jogar fora AQUI" : station.ground() ? "pegar do CHÃO aqui" : "pegar deste BAÚ";
        String[] lines = {name + progress, where, "Clique direito: marcar   Esquerdo: pular   Esc: sair"};

        TextRenderer text = TextRenderer.get();
        text.begin(1.2, false, true);
        double width = 0, height = text.getHeight(true);
        for (String line : lines) width = Math.max(width, text.getWidth(line, true));
        double x = mc.getWindow().getFramebufferWidth() / 2.0, y = 40;
        text.end();

        Renderer2D.COLOR.begin();
        Renderer2D.COLOR.quad(x - width / 2 - 12, y - 8, width + 24, height * lines.length + 16, BACKGROUND);
        Renderer2D.COLOR.render();

        text.begin(1.2, false, true);
        for (int i = 0; i < lines.length; i++) {
            Color color = i == 0 ? ORANGE : i == 1 ? station == null ? RED : GREEN : Color.WHITE;
            text.render(lines[i], x - text.getWidth(lines[i], true) / 2, y + i * height, color, true);
        }
        text.end();
    }

    @EventHandler
    private void onClick(MouseClickEvent event) {
        if (mc.currentScreen != null || event.action != KeyAction.Press) return;

        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            event.cancel();
            next();
        } else if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT) {
            event.cancel();
            Station station = lookedAt();
            if (station == null) return;
            if (trash) module.setTrash(station.pos());
            else module.addStation(station);
            module.info("%s: %s.", trash ? "Lixeira" : station.label(), station.pos().toShortString());
            next();
        }
    }

    /** The station a click would create now, or null. */
    private Station lookedAt() {
        if (!(mc.player.raycast(DISTANCE, 1, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockPos pos = hit.getBlockPos();
        if (!trash && mc.world.getBlockEntity(pos) instanceof Inventory) return new Station(pos, item(), false);
        // Without a color there is no way to know what to pick up.
        if (item() == null && !trash) return null;
        // Items lie inside the block space of carpets and the like, not above it.
        boolean flat = mc.world.getBlockState(pos).getCollisionShape(mc.world, pos).getMax(Direction.Axis.Y) < 0.5;
        return new Station(flat ? pos : pos.offset(hit.getSide()), item(), true);
    }

    @EventHandler
    private void onRender3D(Render3DEvent event) {
        if (mc.player == null) return;
        if (!module.isActive()) module.renderStations(event);
        Station station = lookedAt();
        if (station != null) event.renderer.box(station.pos(), new Color(255, 170, 60, 60), ORANGE, ShapeMode.Both, 0);
    }

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (mc.player == null) return;
        if (!module.isActive()) module.renderStationNames();
        drawInstructions();
    }
}
