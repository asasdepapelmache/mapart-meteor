package com.mapartmeteor.gui;

import com.mapartmeteor.modules.MapartBuilder;
import com.mapartmeteor.modules.Station;
import meteordevelopment.meteorclient.gui.GuiTheme;
import meteordevelopment.meteorclient.gui.WindowScreen;
import meteordevelopment.meteorclient.gui.widgets.containers.WHorizontalList;
import meteordevelopment.meteorclient.gui.widgets.containers.WTable;
import meteordevelopment.meteorclient.gui.widgets.pressable.WButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WConfirmedButton;
import meteordevelopment.meteorclient.gui.widgets.pressable.WMinus;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.item.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** One row per color of the map, with the chests and dupers it comes from. */
public class StationsScreen extends WindowScreen {
    private static final Color OK = new Color(110, 220, 110);
    private static final Color MISSING = new Color(255, 120, 100);

    private final MapartBuilder module;

    public StationsScreen(GuiTheme theme, MapartBuilder module) {
        super(theme, "Baús e dupers");
        this.module = module;
    }

    @Override
    public void initWidgets() {
        if (mc.world == null) {
            add(theme.label("Entre em um mundo para configurar."));
            return;
        }

        Map<Item, Integer> needed = module.neededItems();
        List<Item> unset = needed.keySet().stream().filter(item -> module.stationsFor(item).isEmpty()).toList();
        boolean hasSchematic = module.hasSchematic();

        add(theme.label(hasSchematic
            ? "Clique em Marcar e depois, no mundo, clique com o direito no baú da cor ou no chão onde o duper joga os itens."
            : "Nenhum mapart selecionado no Litematica. Mostrando as cores de carpete.", 600)).expandX();

        WHorizontalList top = add(theme.horizontalList()).expandX().widget();
        if (!unset.isEmpty()) {
            WButton all = top.add(theme.button(unset.size() == 1 ? "Marcar a cor que falta" : "Marcar as " + unset.size() + " cores que faltam, em sequência")).expandX().widget();
            all.tooltip = "Pede o lugar de cada cor, uma depois da outra. Clique esquerdo pula a cor.";
            all.action = () -> StationPicker.start(module, unset);
        }
        WButton any = top.add(theme.button("Baú com vários blocos")).expandX().widget();
        any.tooltip = "Um baú de onde ele pode pegar qualquer bloco do mapa.";
        any.action = () -> {
            List<Item> items = new ArrayList<>();
            items.add(null);
            StationPicker.start(module, items);
        };

        add(theme.horizontalSeparator()).expandX();

        WTable table = add(theme.table()).expandX().widget();
        needed.forEach((item, amount) -> {
            List<Station> stations = module.stationsFor(item);
            table.add(theme.itemWithLabel(item.getDefaultStack(), item.getName().getString()));
            table.add(theme.label(amount == 0 ? hasSchematic ? "pronto" : "" : amount + " (" + (amount + item.getMaxCount() - 1) / item.getMaxCount() + " packs)")).widget().color = theme.textSecondaryColor();
            addPlaces(table, stations);
            WButton mark = table.add(theme.button(stations.isEmpty() ? "Marcar" : "+ outro")).right().widget();
            mark.action = () -> StationPicker.start(module, List.of(item));
            table.row();
        });

        List<Station> general = module.stationsFor(null);
        if (!general.isEmpty()) {
            add(theme.horizontalSeparator("Baús com vários blocos")).expandX();
            addPlaces(add(theme.table()).expandX().widget(), general);
        }

        if (!module.stations().isEmpty()) {
            add(theme.horizontalSeparator()).expandX();
            WConfirmedButton clear = add(theme.confirmedButton("Apagar tudo", "Apagar mesmo?")).expandX().widget();
            clear.action = () -> {
                module.clearStations();
                reload();
            };
        }
    }

    private void addPlaces(WTable table, List<Station> stations) {
        WHorizontalList places = table.add(theme.horizontalList()).expandCellX().widget();
        if (stations.isEmpty()) places.add(theme.label("não marcado")).widget().color = MISSING;
        for (Station station : stations) {
            places.add(theme.label((station.ground() ? "chão " : "baú ") + station.pos().toShortString())).widget().color = OK;
            WMinus remove = places.add(theme.minus()).widget();
            remove.tooltip = "Desmarcar";
            remove.action = () -> {
                module.removeStation(station);
                reload();
            };
        }
    }
}
