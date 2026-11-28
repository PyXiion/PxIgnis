package ru.pyxiion.pxdev.client;

import net.minecraft.client.gui.screens.Screen;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Bounded observation registry and the off-game-thread PNG encoder. */
final class Observations {
    private static final int MAX_RETAINED = 32;

    private final Map<String, Observation> retained = new LinkedHashMap<>();

    static {
        ImageIO.setUseCache(false);
    }

    synchronized String add(Observation observation) {
        String id = "obs-" + UUID.randomUUID();
        retained.put(id, observation);
        while (retained.size() > MAX_RETAINED) {
            Iterator<String> iterator = retained.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
        return id;
    }

    synchronized Observation get(String id) {
        return retained.get(id);
    }

    synchronized void clear() {
        retained.clear();
    }

    static EncodedPng encode(int[] pixels, int width, int height) throws IOException {
        if (width <= 0 || height <= 0 || pixels.length != width * height) {
            throw new IOException("invalid framebuffer image");
        }
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, width, height, pixels, 0, width);
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(1024, width * height / 4));
        if (!ImageIO.write(image, "png", out)) {
            throw new IOException("no PNG encoder is available");
        }
        byte[] png = out.toByteArray();
        if (png.length > Bridge.MAX_PNG_BYTES) {
            throw new IOException("PNG exceeds the 32 MiB bound");
        }
        return new EncodedPng(width, height, png);
    }
}

record Observation(long epoch, Object level, Object player, Screen screen,
                   int framebufferW, int framebufferH,
                   int guiW, int guiH, int guiScale,
                   int screenW, int screenH,
                   int imageW, int imageH) {

    double guiX(int x) {
        if (x < 0 || x >= imageW) {
            throw Reject.rejected("x is outside the observation image");
        }
        return x * (double) guiW / imageW;
    }

    double guiY(int y) {
        if (y < 0 || y >= imageH) {
            throw Reject.rejected("y is outside the observation image");
        }
        return y * (double) guiH / imageH;
    }
}

record EncodedPng(int width, int height, byte[] bytes) {}
