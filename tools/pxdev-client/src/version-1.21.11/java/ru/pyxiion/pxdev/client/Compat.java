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
import net.minecraft.world.Difficulty;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.lwjgl.glfw.GLFW;
import ru.pyxiion.pxdev.client.mixin.MouseHandlerInvoker;

import java.util.function.Consumer;
import java.util.function.Function;

/** Target-specific client APIs (1.21.11). */
final class Compat {
    static final String TARGET = "1.21.11";

    static Screen screen(Minecraft minecraft) {
        return minecraft.screen;
    }

    static Overlay overlay(Minecraft minecraft) {
        return minecraft.getOverlay();
    }

    static boolean clientReady(Minecraft minecraft) {
        return true;
    }

    static void charTyped(Screen screen, int codepoint) {
        screen.charTyped(new CharacterEvent(codepoint, 0));
    }

    static int mouseButton(String name) {
        return switch (name) {
            case "left" -> GLFW.GLFW_MOUSE_BUTTON_LEFT;
            case "right" -> GLFW.GLFW_MOUSE_BUTTON_RIGHT;
            default -> throw new IllegalArgumentException(name);
        };
    }

    static void scroll(Minecraft minecraft, double steps) {
        ((MouseHandlerInvoker) minecraft.mouseHandler).pxdev$onScroll(minecraft.getWindow().handle(), 0.0, steps);
    }

    static void capture(Minecraft minecraft, Consumer<NativeImage> callback) {
        Screenshot.takeScreenshot(minecraft.getMainRenderTarget(), callback);
    }

    static boolean loadingScreen(Screen screen) {
        return screen instanceof ConnectScreen
                || screen instanceof GenericMessageScreen
                || screen instanceof ProgressScreen
                || screen instanceof LevelLoadingScreen;
    }

    static boolean hudHidden(Minecraft minecraft) {
        return minecraft.options.hideGui;
    }

    static void setHudHidden(Minecraft minecraft, boolean hidden) {
        minecraft.options.hideGui = hidden;
    }

    static boolean isMainCamera(Minecraft minecraft, Camera camera) {
        return minecraft.gameRenderer.getMainCamera() == camera;
    }

    static void openWorld(Minecraft minecraft, String world, boolean create, boolean flat, Screen parent) {
        WorldOpenFlows flows = minecraft.createWorldOpenFlows();
        if (!create) {
            flows.openWorld(world, () -> {});
            return;
        }
        LevelSettings settings = new LevelSettings(world, GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                new GameRules(FeatureFlags.VANILLA_SET), WorldDataConfiguration.DEFAULT);
        Function<HolderLookup.Provider, WorldDimensions> dimensions = flat
                ? WorldPresets::createFlatWorldDimensions
                : WorldPresets::createNormalWorldDimensions;
        flows.createFreshLevel(world, settings, WorldOptions.defaultWithRandomSeed(), dimensions, parent);
    }

    private Compat() {}
}
