package ru.pyxiion.pxdev.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.GenericMessageScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.Overlay;
import net.minecraft.client.gui.screens.ProgressScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

import java.util.function.Consumer;
import java.util.function.Function;

/** Target-specific client APIs (26.3). */
final class Compat {
    static final String TARGET = "26.3";

    static Screen screen(Minecraft minecraft) {
        return minecraft.gui == null ? null : minecraft.gui.screen();
    }

    static Overlay overlay(Minecraft minecraft) {
        return minecraft.gui == null ? null : minecraft.gui.overlay();
    }

    static boolean clientReady(Minecraft minecraft) {
        return minecraft.gui != null;
    }

    static void charTyped(Screen screen, int codepoint) {
        screen.charTyped(new CharacterEvent(codepoint));
    }

    static int mouseButton(String name) {
        return switch (name) {
            // SDL3 SDL_BUTTON_LEFT / SDL_BUTTON_RIGHT (the 26.3 input API uses SDL button codes).
            case "left" -> 1;
            case "right" -> 3;
            default -> throw new IllegalArgumentException(name);
        };
    }

    static void scroll(Minecraft minecraft, double steps) {
        minecraft.mouseHandler.onScroll(minecraft.getWindow().handle(), 0.0, steps);
    }

    static void capture(Minecraft minecraft, Consumer<NativeImage> callback) {
        Screenshot.takeScreenshot(minecraft.gameRenderer.mainRenderTarget(), callback);
    }

    static boolean loadingScreen(Screen screen) {
        return screen instanceof ConnectScreen
                || screen instanceof GenericMessageScreen
                || screen instanceof ProgressScreen
                || screen instanceof LevelLoadingScreen;
    }

    static boolean hudHidden(Minecraft minecraft) {
        return minecraft.gui.hud.isHidden();
    }

    static void setHudHidden(Minecraft minecraft, boolean hidden) {
        if (minecraft.gui.hud.isHidden() != hidden) {
            minecraft.gui.hud.toggle();
        }
    }

    static boolean isMainCamera(Minecraft minecraft, Camera camera) {
        return minecraft.gameRenderer.mainCamera() == camera;
    }

    static void openWorld(Minecraft minecraft, String world, boolean create, boolean flat, Screen parent) {
        WorldOpenFlows flows = minecraft.createWorldOpenFlows();
        if (!create) {
            flows.openWorld(world, () -> {});
            return;
        }
        LevelSettings settings = new LevelSettings(world, GameType.CREATIVE,
                LevelSettings.DifficultySettings.DEFAULT, true, WorldDataConfiguration.DEFAULT);
        Function<HolderLookup.Provider, WorldDimensions> dimensions = flat
                ? registries -> registries.lookupOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT)
                        .value()
                        .createWorldDimensions()
                : WorldPresets::createNormalWorldDimensions;
        flows.createFreshLevel(world, settings, WorldOptions.defaultWithRandomSeed(), dimensions, parent);
    }

    private Compat() {}
}
