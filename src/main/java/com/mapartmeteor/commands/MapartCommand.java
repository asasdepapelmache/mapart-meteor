package com.mapartmeteor.commands;

import com.mapartmeteor.gui.StationsScreen;
import com.mapartmeteor.modules.MapartBuilder;
import com.mapartmeteor.modules.Station;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.gui.GuiThemes;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.Utils;
import net.minecraft.command.CommandSource;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.util.List;
import java.util.Map;

public class MapartCommand extends Command {
    public MapartCommand() {
        super("mapart", "Controla o mapart-builder.");
    }

    @Override
    public void build(LiteralArgumentBuilder<CommandSource> builder) {
        builder.executes(context -> {
            info("Mapart: %s.", module().status());
            return SINGLE_SUCCESS;
        });

        builder.then(literal("start").executes(context -> {
            if (!module().isActive()) module().toggle();
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("stop").executes(context -> {
            if (module().isActive()) module().toggle();
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("pause").executes(context -> {
            if (module().isActive()) module().setPaused(!module().isPaused());
            else error("O módulo está desligado.");
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("gui").executes(context -> {
            Utils.screenToOpen = new StationsScreen(GuiThemes.get(), module());
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("materials").executes(context -> {
            Map<Item, Integer> missing = module().missingMaterials();
            if (missing == null) error("Nenhuma schematic selecionada no Litematica.");
            else if (missing.isEmpty()) info("Você já tem todos os materiais.");
            else info("Ainda faltam: %s.", MapartBuilder.describe(missing));
            return SINGLE_SUCCESS;
        }));

        builder.then(literal("chest")
            .then(literal("add").executes(context -> editChest(true)))
            .then(literal("remove").executes(context -> editChest(false)))
            .then(literal("clear").executes(context -> {
                module().clearStations();
                info("Lista de baús e dupers apagada.");
                return SINGLE_SUCCESS;
            }))
            .then(literal("list").executes(context -> {
                if (module().stations().isEmpty()) info("Nada marcado nesta dimensão.");
                for (Station station : module().stations()) info("%s em %s.", station.label(), station.pos().toShortString());
                return SINGLE_SUCCESS;
            }))
        );
    }

    private int editChest(boolean add) {
        if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK
            || add && !(mc.world.getBlockEntity(hit.getBlockPos()) instanceof Inventory)) {
            error("Olhe para um baú, barril ou shulker.");
            return SINGLE_SUCCESS;
        }

        BlockPos pos = hit.getBlockPos();
        if (add) {
            module().addStation(new Station(pos, null, false));
            info("Baú marcado em %s.", pos.toShortString());
        } else {
            List<Station> found = module().stations().stream().filter(s -> s.pos().equals(pos)).toList();
            found.forEach(module()::removeStation);
            info(found.isEmpty() ? "O bloco em %s não estava marcado." : "Baú desmarcado em %s.", pos.toShortString());
        }
        return SINGLE_SUCCESS;
    }

    private static MapartBuilder module() {
        return Modules.get().get(MapartBuilder.class);
    }
}
