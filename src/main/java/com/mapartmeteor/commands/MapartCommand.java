package com.mapartmeteor.commands;

import com.mapartmeteor.modules.MapartBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import meteordevelopment.meteorclient.commands.Command;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.command.CommandSource;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.Item;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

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
                module().clearChests();
                info("Lista de baús apagada.");
                return SINGLE_SUCCESS;
            }))
            .then(literal("list").executes(context -> {
                if (module().chests().isEmpty()) info("Nenhum baú marcado nesta dimensão.");
                for (BlockPos pos : module().chests()) info("Baú em %s.", pos.toShortString());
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
        boolean changed = module().editChest(pos, add);
        if (add) info(changed ? "Baú marcado em %s." : "O baú em %s já estava marcado.", pos.toShortString());
        else info(changed ? "Baú desmarcado em %s." : "O bloco em %s não estava marcado.", pos.toShortString());
        return SINGLE_SUCCESS;
    }

    private static MapartBuilder module() {
        return Modules.get().get(MapartBuilder.class);
    }
}
