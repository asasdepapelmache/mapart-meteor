package com.mapartmeteor;

import com.mapartmeteor.commands.MapartCommand;
import com.mapartmeteor.modules.MapartBuilder;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.commands.Commands;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;

public class MapartAddon extends MeteorAddon {
    public static final Category CATEGORY = new Category("Mapart");

    @Override
    public void onInitialize() {
        Modules.get().add(new MapartBuilder());
        Commands.add(new MapartCommand());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.mapartmeteor";
    }
}
