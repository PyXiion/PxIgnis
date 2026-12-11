package ru.pyxiion.pxdev.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.pyxiion.pxdev.client.mixin.AbstractContainerScreenAccessor;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Wire dispatch, connection lifecycle and captures. Game state is only touched on the client thread; socket handlers
 * block on those tasks from their own threads.
 */
final class Bridge {
    static final int MAX_PNG_BYTES = 32 * 1024 * 1024;

    private static final long GAME_TASK_TIMEOUT_MS = 5_000L;
    private static final long JOIN_TIMEOUT_MS = 30_000L;
    private static final long OPEN_TIMEOUT_MS = 60_000L;
    private static final long DISCONNECT_TIMEOUT_MS = 30_000L;
    private static final long OBSERVE_TIMEOUT_MS = 6_500L;
    private static final long RENDER_TIMEOUT_MS = 10_000L;
    private static final long JOIN_GRACE_MS = 2_000L;
    private static final Pattern INSTANCE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final Pattern WORLD_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    private static final String LAUNCH_ID = UUID.randomUUID().toString();

    private final ChatLog chat = new ChatLog(LAUNCH_ID);
    private final Observations observations = new Observations();
    private final Actions actions = new Actions(this);
    private final AtomicLong epochCounter = new AtomicLong();

    private volatile String instanceName;
    private volatile long epoch;
    private volatile boolean connected;
    private volatile String currentEndpoint;
    private volatile String playerName;
    private volatile String lastDisconnectReason;
    private volatile ClientPacketListener playHandler;
    private volatile Pending pending;
    private volatile long lastAttemptStartedAt;
    private long tickCounter;

    void register() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> tickCounter++);
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> onJoin(handler));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onDisconnect(handler));
        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, timestamp) ->
                chat.add("chat", text(message), sender == null ? null : sender.name()));
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) {
                chat.add("system", text(message), null);
            }
        });
    }

    void start() {
        String socketDir = System.getenv("PXDEV_SOCKET_DIR");
        String instance = System.getenv("PXDEV_INSTANCE");
        boolean hasDir = socketDir != null && !socketDir.isBlank();
        boolean hasInstance = instance != null && !instance.isBlank();
        if (!hasDir && !hasInstance) {
            PxdevClient.LOGGER.info("pxdev bridge inactive; PXDEV_SOCKET_DIR and PXDEV_INSTANCE are not set");
            return;
        }
        if (!hasDir || !hasInstance) {
            PxdevClient.LOGGER.error("pxdev bridge disabled: PXDEV_SOCKET_DIR and PXDEV_INSTANCE must be set together");
            return;
        }
        if (!INSTANCE_NAME.matcher(instance).matches()) {
            PxdevClient.LOGGER.error("pxdev bridge disabled: PXDEV_INSTANCE='{}' is not a valid name", instance);
            return;
        }

        instanceName = instance;
        try {
            Bridge owner = this;
            SocketServer server = SocketServer.start(instance, Path.of(socketDir), new SocketServer.Handler() {
                @Override
                public Reply handle(JsonObject request, RequestControl control) {
                    return owner.handle(request, control);
                }

                @Override
                public void cancel(RequestControl control) {
                    owner.cancel(control);
                }
            });
            Runtime.getRuntime().addShutdownHook(new Thread(server::close, "pxdev-socket-close"));
            PxdevClient.LOGGER.info("pxdev bridge for '{}' listening on {} (target {})",
                    instance, server.path(), Compat.TARGET);
        } catch (Throwable error) {
            PxdevClient.LOGGER.error("pxdev bridge for '{}' could not start", instance, error);
        }
    }

    private void onEndTick(Minecraft minecraft) {
        actions.tick(minecraft);
        checkPending(minecraft);
    }

    Reply handle(JsonObject request, RequestControl control) {
        try {
            return dispatch(request, control);
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        } catch (Throwable error) {
            PxdevClient.LOGGER.warn("pxdev request failed", error);
            return Reply.error("unknown", "internal bridge error");
        }
    }

    private Reply dispatch(JsonObject request, RequestControl control) {
        if (instanceName == null) {
            throw Reject.rejected("pxdev bridge is not enabled in this client");
        }
        String op = Wire.string(request, "op");
        return switch (op) {
            case "status" -> status();
            case "messages" -> messages(request);
            case "join" -> join(request, control);
            case "open" -> open(request, control);
            case "disconnect" -> disconnect(control);
            case "observe" -> observe();
            case "render" -> render(request, control);
            case "act" -> actions.handle(request, control);
            default -> throw Reject.rejected("unknown op '" + op + "'");
        };
    }

    private Reply status() {
        Minecraft minecraft = minecraft();
        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "ok");
        response.addProperty("ready", ViewCapture.ready());

        var activePacks = new JsonArray();
        minecraft.getResourceManager().listPacks().forEach(pack -> activePacks.add(pack.packId()));
        response.add("active_resource_packs", activePacks);

        String state = connectionState(minecraft);
        response.addProperty("state", state);
        boolean inWorld = "in_world".equals(state);
        boolean integrated = inWorld && minecraft.hasSingleplayerServer();
        response.addProperty("integrated", integrated);

        String host = null;
        Integer port = null;
        if (inWorld && !integrated) {
            ServerData server = minecraft.getCurrentServer();
            if (server != null) {
                try {
                    ServerAddress address = ServerAddress.parseString(server.ip);
                    host = address.getHost();
                    port = address.getPort();
                } catch (RuntimeException ignored) {
                    // An unparseable saved address leaves host/port null rather than failing the status request.
                }
            }
        }
        if (host == null) {
            response.add("host", JsonNull.INSTANCE);
        } else {
            response.addProperty("host", host);
        }
        if (port == null) {
            response.add("port", JsonNull.INSTANCE);
        } else {
            response.addProperty("port", port);
        }

        if (inWorld) {
            response.addProperty("player_uuid", minecraft.player.getUUID().toString());
            response.addProperty("dimension", minecraft.player.level().dimension().identifier().toString());
        } else {
            response.add("player_uuid", JsonNull.INSTANCE);
            response.add("dimension", JsonNull.INSTANCE);
        }

        Screen screen = Compat.screen(minecraft);
        if (screen == null) {
            response.add("screen", JsonNull.INSTANCE);
        } else {
            response.addProperty("screen", screenType(screen));
        }
        return Reply.json(response);
    }

    private String connectionState(Minecraft minecraft) {
        if (!Compat.clientReady(minecraft) || !minecraft.isGameLoadFinished()) {
            return "connecting";
        }
        Screen screen = Compat.screen(minecraft);
        if (Compat.overlay(minecraft) != null || Compat.loadingScreen(screen)) {
            return "connecting";
        }
        if (minecraft.level != null && minecraft.player != null) {
            return "in_world";
        }
        if (connected || minecraft.getConnection() != null || pending != null) {
            return "connecting";
        }
        if (screen instanceof TitleScreen) {
            return "title";
        }
        if (screen instanceof DisconnectedScreen) {
            return "disconnected";
        }
        if (screen == null) {
            return "title";
        }
        return "screen";
    }

    private Reply messages(JsonObject request) {
        requireConnected();
        String after = Wire.optionalString(request, "after");
        JsonObject page = chat.page(after);
        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "messages");
        response.add("messages", page.get("messages"));
        response.addProperty("next_cursor", page.get("next_cursor").getAsString());
        response.addProperty("gap", page.get("gap").getAsBoolean());
        return Reply.json(response);
    }

    private Reply join(JsonObject request, RequestControl control) {
        String host = Wire.string(request, "host");
        int port = Wire.integer(request, "port");
        if (host.isBlank() || host.length() > 255 || host.chars().anyMatch(c -> c <= 0x20 || c == 0x7f)) {
            throw Reject.rejected("invalid host");
        }
        if (port < 1 || port > 65535) {
            throw Reject.rejected("port is outside 1..65535");
        }
        String endpoint = host + ":" + port;
        CompletableFuture<PendingResult> future = new CompletableFuture<>();

        try {
            game(control, () -> {
                Minecraft minecraft = minecraft();
                if (!Compat.clientReady(minecraft) || !minecraft.isGameLoadFinished()) {
                    throw Reject.rejected("client is still starting");
                }
                if (connected && endpoint.equals(currentEndpoint)) {
                    if (minecraft.level != null && minecraft.player != null) {
                        future.complete(PendingResult.ok(
                                playerName != null ? playerName : minecraft.getUser().getName()));
                        return null;
                    }
                    throw Reject.rejected("client is already joining this endpoint");
                }
                if (connected || minecraft.level != null) {
                    throw Reject.rejected("client is already in a world; disconnect first");
                }
                if (pending != null) {
                    throw Reject.rejected("client is already " + pending.describe());
                }
                Screen screen = Compat.screen(minecraft);
                if (minecraft.getConnection() != null || screen instanceof ConnectScreen) {
                    throw Reject.rejected("client is already connecting");
                }
                if (screen != null && !(screen instanceof TitleScreen) && !(screen instanceof DisconnectedScreen)) {
                    throw Reject.rejected("join requires the title or disconnected screen");
                }
                if (Compat.overlay(minecraft) != null) {
                    throw Reject.rejected("an overlay is active");
                }

                Pending attempt = new Pending(Attempt.JOIN, endpoint, control, future);
                pending = attempt;
                lastAttemptStartedAt = System.nanoTime();
                lastDisconnectReason = null;
                try {
                    Screen parent = screen != null ? screen : new TitleScreen();
                    ServerData data = new ServerData("pxdev", endpoint, ServerData.Type.OTHER);
                    ConnectScreen.startConnecting(parent, minecraft, ServerAddress.parseString(endpoint), data, false, null);
                } catch (Throwable error) {
                    if (pending == attempt) {
                        pending = null;
                    }
                    throw Reject.rejected("cannot start connection: " + rootMessage(error));
                }
                return null;
            });
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        }

        PendingResult result = await(future, JOIN_TIMEOUT_MS, "join", control);
        if (result.error != null) {
            return Reply.error(result.status, result.error);
        }
        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "joined");
        response.addProperty("player", result.player);
        response.addProperty("endpoint", endpoint);
        return Reply.json(response);
    }

    private Reply open(JsonObject request, RequestControl control) {
        String world = Wire.string(request, "world");
        boolean create = Wire.bool(request, "create");
        boolean flat = Wire.bool(request, "flat");
        if (flat && !create) {
            throw Reject.rejected("flat requires create");
        }
        if (!WORLD_ID.matcher(world).matches()) {
            throw Reject.rejected("world must match [A-Za-z0-9][A-Za-z0-9._-]{0,63}");
        }
        CompletableFuture<PendingResult> future = new CompletableFuture<>();

        try {
            game(control, () -> {
                Minecraft minecraft = minecraft();
                if (!Compat.clientReady(minecraft) || !minecraft.isGameLoadFinished()) {
                    throw Reject.rejected("client is still starting");
                }
                if (connected || minecraft.level != null) {
                    throw Reject.rejected("client is already in a world; disconnect first");
                }
                if (pending != null) {
                    throw Reject.rejected("client is already " + pending.describe());
                }
                Screen screen = Compat.screen(minecraft);
                if (minecraft.getConnection() != null || screen instanceof ConnectScreen) {
                    throw Reject.rejected("client is already connecting");
                }
                if (screen != null && !(screen instanceof TitleScreen) && !(screen instanceof DisconnectedScreen)) {
                    throw Reject.rejected("open requires the title or disconnected screen");
                }
                if (Compat.overlay(minecraft) != null) {
                    throw Reject.rejected("an overlay is active");
                }
                boolean exists = minecraft.getLevelSource().levelExists(world);
                if (create && exists) {
                    throw Reject.rejected("world '" + world + "' already exists");
                }
                if (!create && !exists) {
                    throw Reject.rejected("world '" + world + "' does not exist");
                }

                Pending attempt = new Pending(Attempt.OPEN, null, control, future);
                pending = attempt;
                lastAttemptStartedAt = System.nanoTime();
                lastDisconnectReason = null;
                try {
                    Screen parent = screen != null ? screen : new TitleScreen();
                    Compat.openWorld(minecraft, world, create, flat, parent);
                } catch (Throwable error) {
                    if (pending == attempt) {
                        pending = null;
                    }
                    throw Reject.rejected("cannot open world: " + rootMessage(error));
                }
                return null;
            }, OPEN_TIMEOUT_MS);
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        }

        PendingResult result = await(future, OPEN_TIMEOUT_MS, "open", control);
        if (result.error != null) {
            return Reply.error(result.status, result.error);
        }
        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "opened");
        response.addProperty("world", world);
        response.addProperty("player", result.player);
        response.addProperty("integrated", true);
        return Reply.json(response);
    }

    private Reply disconnect(RequestControl control) {
        try {
            game(control, () -> {
                Minecraft minecraft = minecraft();
                if (!connected && minecraft.level == null && minecraft.getConnection() == null) {
                    throw Reject.rejected("client is not connected");
                }
                Pending attempt = pending;
                pending = null;
                if (attempt != null) {
                    attempt.future.complete(PendingResult.fail("disconnected"));
                }
                minecraft.disconnect(new TitleScreen(), false);
                return null;
            }, DISCONNECT_TIMEOUT_MS);
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        }
        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "disconnected");
        return Reply.json(response);
    }

    private Reply observe() {
        long captureEpoch = requireInWorld();
        Minecraft minecraft = minecraft();
        CompletableFuture<Capture> future = new CompletableFuture<>();

        try {
            minecraft.execute(() -> {
                if (!inWorldFor(captureEpoch)) {
                    future.completeExceptionally(Reject.rejected("connection changed before capture"));
                    return;
                }
                Meta meta = meta(minecraft);
                try {
                    Compat.capture(minecraft, image -> {
                        try {
                            future.complete(finish(meta, minecraft, image.getWidth(), image.getHeight(),
                                    image.getPixels(), captureEpoch));
                        } catch (Throwable error) {
                            future.completeExceptionally(error);
                        } finally {
                            image.close();
                        }
                    });
                } catch (Throwable error) {
                    future.completeExceptionally(error);
                }
            });
        } catch (Throwable error) {
            return Reply.error("unknown", "cannot schedule capture");
        }

        Capture capture;
        try {
            capture = future.get(OBSERVE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            return Reply.error("unknown", "capture timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Reply.error("unknown", "capture interrupted");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Reject reject) {
                return Reply.error(reject.status, reject.getMessage());
            }
            PxdevClient.LOGGER.warn("pxdev capture failed", cause);
            return Reply.error("unknown", "capture failed");
        }
        return captured(capture);
    }

    private Reply render(JsonObject request, RequestControl control) {
        Vec3 at = Wire.vector(request, "at");
        Vec3 lookAt = Wire.vector(request, "look_at");
        double dx = lookAt.x - at.x;
        double dy = lookAt.y - at.y;
        double dz = lookAt.z - at.z;
        double horizontal = Math.hypot(dx, dz);
        if (horizontal < 1.0e-9 && Math.abs(dy) < 1.0e-9) {
            throw Reject.rejected("look_at must differ from at");
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(Math.atan2(-dy, horizontal));
        ViewCapture.View view = new ViewCapture.View(at.x, at.y, at.z, yaw, pitch);
        long captureEpoch = requireInWorld();

        RenderPlan plan;
        try {
            plan = game(control, captureEpoch, () -> {
                Minecraft minecraft = minecraft();
                if (Compat.screen(minecraft) != null) {
                    throw Reject.rejected("render requires no open screen");
                }
                if (Compat.overlay(minecraft) != null) {
                    throw Reject.rejected("an overlay is active");
                }
                return new RenderPlan(meta(minecraft), ViewCapture.arm(minecraft, view));
            });
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        }

        NativeImage image;
        try {
            image = plan.image().get(RENDER_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            cancelViewCapture();
            return Reply.error("unknown", "render timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            cancelViewCapture();
            return Reply.error("unknown", "render interrupted");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Reject reject) {
                return Reply.error(reject.status, reject.getMessage());
            }
            PxdevClient.LOGGER.warn("pxdev free-camera capture failed", cause);
            return Reply.error("unknown", "render failed");
        }

        try {
            Capture capture = finish(plan.meta(), minecraft(), image.getWidth(), image.getHeight(),
                    image.getPixels(), captureEpoch);
            JsonObject viewJson = new JsonObject();
            viewJson.add("at", point(at));
            viewJson.add("look_at", point(lookAt));
            viewJson.addProperty("yaw", yaw);
            viewJson.addProperty("pitch", pitch);
            capture.state.add("view", viewJson);
            return captured(capture);
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        } catch (Throwable error) {
            PxdevClient.LOGGER.warn("pxdev free-camera snapshot failed", error);
            return Reply.error("unknown", "render failed");
        } finally {
            image.close();
        }
    }

    private Reply captured(Capture capture) {
        EncodedPng png;
        try {
            png = Observations.encode(capture.pixels, capture.width, capture.height);
        } catch (IOException ex) {
            return Reply.error("unknown", "cannot encode PNG: " + ex.getMessage());
        }
        String observationId = observations.add(new Observation(capture.epoch, capture.level, capture.player,
                capture.screen, capture.width, capture.height, capture.guiW, capture.guiH, capture.guiScale,
                capture.screenW, capture.screenH, png.width(), png.height()));

        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "captured");
        response.addProperty("observation_id", observationId);
        response.addProperty("png_bytes", png.bytes().length);
        response.add("state", capture.state);
        return Reply.png(response, png.bytes());
    }

    private Capture finish(Meta meta, Minecraft minecraft, int width, int height, int[] pixels, long captureEpoch) {
        if (!connected || epoch != captureEpoch) {
            throw Reject.rejected("connection changed during capture");
        }
        if (Compat.screen(minecraft) != meta.screen
                || minecraft.level != meta.level
                || minecraft.player != meta.player) {
            throw Reject.rejected("view changed during capture");
        }
        Window window = minecraft.getWindow();
        if (window.getGuiScaledWidth() != meta.guiW
                || window.getGuiScaledHeight() != meta.guiH
                || window.getGuiScale() != meta.guiScale) {
            throw Reject.rejected("viewport changed during capture");
        }
        if (meta.screen != null && (meta.screen.width != meta.screenW || meta.screen.height != meta.screenH)) {
            throw Reject.rejected("screen resized during capture");
        }
        if (width <= 0 || height <= 0 || pixels.length != width * height) {
            throw Reject.rejected("invalid framebuffer image");
        }

        JsonObject image = new JsonObject();
        image.addProperty("framebuffer_width", width);
        image.addProperty("framebuffer_height", height);
        image.addProperty("gui_width", meta.guiW);
        image.addProperty("gui_height", meta.guiH);
        image.addProperty("gui_scale", meta.guiScale);
        meta.state.add("image", image);
        if (meta.slots != null) {
            JsonArray slots = new JsonArray();
            double scaleX = width / (double) meta.guiW;
            double scaleY = height / (double) meta.guiH;
            for (SlotMeta slot : meta.slots) {
                JsonObject json = new JsonObject();
                json.addProperty("index", slot.index);
                if (slot.item == null) {
                    json.add("item", JsonNull.INSTANCE);
                    json.addProperty("count", 0);
                } else {
                    json.addProperty("item", slot.item);
                    json.addProperty("count", slot.count);
                }
                json.addProperty("x", Math.round(slot.guiX * scaleX));
                json.addProperty("y", Math.round(slot.guiY * scaleY));
                json.addProperty("width", Math.max(1L, Math.round(16 * scaleX)));
                json.addProperty("height", Math.max(1L, Math.round(16 * scaleY)));
                slots.add(json);
            }
            JsonObject screen = meta.state.getAsJsonObject("screen");
            screen.add("slots", slots);
            screen.addProperty("slot_space", "image_pixels");
        }

        return new Capture(width, height, pixels, captureEpoch, meta.state, meta.level, meta.player, meta.screen,
                meta.guiW, meta.guiH, meta.guiScale, meta.screenW, meta.screenH);
    }

    /** Capture-scoped state read on the game thread at the moment the frame is requested. */
    private Meta meta(Minecraft minecraft) {
        Window window = minecraft.getWindow();
        Screen screen = Compat.screen(minecraft);
        ClientLevel level = minecraft.level;
        LocalPlayer player = minecraft.player;

        JsonObject playerJson = null;
        if (player != null) {
            playerJson = new JsonObject();
            playerJson.addProperty("name", minecraft.getUser().getName());
            playerJson.addProperty("x", player.getX());
            playerJson.addProperty("y", player.getY());
            playerJson.addProperty("z", player.getZ());
            playerJson.addProperty("yaw", player.getYRot());
            playerJson.addProperty("pitch", player.getXRot());
            playerJson.addProperty("dimension", player.level().dimension().identifier().toString());
        }

        JsonObject crosshairJson = level == null ? null : crosshair(minecraft, level);

        JsonObject screenJson = null;
        List<SlotMeta> slots = null;
        int screenWidth = 0;
        int screenHeight = 0;
        if (screen != null) {
            screenWidth = screen.width;
            screenHeight = screen.height;
            screenJson = new JsonObject();
            screenJson.addProperty("type", screenType(screen));
            screenJson.addProperty("class", screen.getClass().getName());
            screenJson.addProperty("title", screen.getTitle().getString());
            screenJson.addProperty("width", screenWidth);
            screenJson.addProperty("height", screenHeight);
            if (screen instanceof AbstractContainerScreen<?> container) {
                slots = slots(container);
            }
        }

        JsonObject state = new JsonObject();
        state.addProperty("connected", connected);
        state.addProperty("epoch", epoch);
        if (currentEndpoint != null) {
            state.addProperty("endpoint", currentEndpoint);
        }
        state.add("player", playerJson == null ? JsonNull.INSTANCE : playerJson);
        state.add("crosshair", crosshairJson == null ? JsonNull.INSTANCE : crosshairJson);
        state.add("screen", screenJson == null ? JsonNull.INSTANCE : screenJson);

        return new Meta(state, level, player, screen, slots, window.getGuiScaledWidth(),
                window.getGuiScaledHeight(), window.getGuiScale(), screenWidth, screenHeight);
    }

    /** Menu slots with their item and GUI-scaled origin; the image-pixel conversion happens in finish(). */
    private static List<SlotMeta> slots(AbstractContainerScreen<?> screen) {
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        int left = accessor.pxdev$leftPos();
        int top = accessor.pxdev$topPos();
        List<SlotMeta> slots = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (!slot.isActive()) {
                continue;
            }
            ItemStack stack = slot.getItem();
            String item = null;
            int count = 0;
            if (!stack.isEmpty()) {
                item = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                count = stack.getCount();
            }
            slots.add(new SlotMeta(slot.index, item, count, left + slot.x, top + slot.y));
        }
        return List.copyOf(slots);
    }

    private static JsonObject point(Vec3 point) {
        JsonObject json = new JsonObject();
        json.addProperty("x", point.x);
        json.addProperty("y", point.y);
        json.addProperty("z", point.z);
        return json;
    }

    private static JsonObject crosshair(Minecraft minecraft, ClientLevel level) {
        JsonObject json = new JsonObject();
        HitResult hit = minecraft.hitResult;
        if (hit == null) {
            json.addProperty("type", "miss");
            return json;
        }
        json.addProperty("type", hit.getType().name().toLowerCase(Locale.ROOT));
        Vec3 location = hit.getLocation();
        json.addProperty("hit_x", location.x);
        json.addProperty("hit_y", location.y);
        json.addProperty("hit_z", location.z);
        if (hit instanceof BlockHitResult blockHit) {
            BlockPos pos = blockHit.getBlockPos();
            json.addProperty("x", pos.getX());
            json.addProperty("y", pos.getY());
            json.addProperty("z", pos.getZ());
            json.addProperty("block", BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).toString());
            json.addProperty("face", blockHit.getDirection().name().toLowerCase(Locale.ROOT));
        } else if (hit instanceof EntityHitResult entityHit) {
            json.addProperty("entity",
                    BuiltInRegistries.ENTITY_TYPE.getKey(entityHit.getEntity().getType()).toString());
            json.addProperty("entity_id", entityHit.getEntity().getId());
        }
        return json;
    }

    private static String screenType(Screen screen) {
        if (screen instanceof TitleScreen) {
            return "title";
        }
        if (screen instanceof DisconnectedScreen) {
            return "disconnected";
        }
        if (screen instanceof ConnectScreen) {
            return "connecting";
        }
        return "screen";
    }

    private void onJoin(ClientPacketListener handler) {
        Minecraft minecraft = minecraft();
        playHandler = handler;
        epoch = epochCounter.incrementAndGet();
        connected = true;
        playerName = handler.getLocalGameProfile().name();
        lastDisconnectReason = null;
        chat.begin(epoch);
        observations.clear();
        actions.cancelAll("connection established");

        Pending attempt = pending;
        currentEndpoint = attempt != null ? attempt.endpoint : endpointOf(minecraft);
        if (instanceName != null) {
            PxdevClient.LOGGER.info("pxdev client '{}' joined as {}", instanceName, playerName);
        }
    }

    private void onDisconnect(ClientPacketListener handler) {
        ClientPacketListener current = playHandler;
        if (current != null && handler != current) {
            return;
        }
        playHandler = null;
        boolean wasConnected = connected;
        connected = false;
        epoch = epochCounter.incrementAndGet();
        currentEndpoint = null;
        observations.clear();
        actions.cancelAll("disconnected");

        Pending attempt = pending;
        if (attempt != null) {
            scheduleFailure(attempt);
        }
        if (wasConnected && instanceName != null) {
            PxdevClient.LOGGER.info("pxdev client '{}' disconnected", instanceName);
        }
    }

    private void scheduleFailure(Pending attempt) {
        CompletableFuture.delayedExecutor(2, TimeUnit.SECONDS).execute(() -> {
            if (pending == attempt) {
                pending = null;
                String reason = lastDisconnectReason;
                attempt.future.complete(PendingResult.fail(reason != null ? reason : "disconnected before entry"));
            }
        });
    }

    /** Called by the disconnect-screen mixin on the client thread. */
    void onDisconnectScreen(String reason) {
        String text = reason == null || reason.isBlank() ? "disconnected" : reason.trim();
        lastDisconnectReason = text;
        Pending attempt = pending;
        if (attempt != null) {
            pending = null;
            attempt.future.complete(PendingResult.fail(text));
        }
    }

    private void checkPending(Minecraft minecraft) {
        Pending attempt = pending;
        if (attempt == null) {
            return;
        }
        if (attempt.control.cancelled()) {
            pending = null;
            attempt.future.completeExceptionally(Reject.rejected("request cancelled"));
            return;
        }
        if (minecraft.level != null && minecraft.player != null
                && Compat.overlay(minecraft) == null
                && !Compat.loadingScreen(Compat.screen(minecraft))) {
            pending = null;
            if (attempt.kind == Attempt.JOIN) {
                currentEndpoint = attempt.endpoint;
            }
            String name = playerName != null ? playerName : minecraft.getUser().getName();
            attempt.future.complete(PendingResult.ok(name));
            return;
        }
        if (attempt.kind != Attempt.JOIN || connected) {
            return;
        }
        if ((System.nanoTime() - lastAttemptStartedAt) / 1_000_000L < JOIN_GRACE_MS) {
            return;
        }
        Screen screen = Compat.screen(minecraft);
        if (screen instanceof ConnectScreen || screen instanceof DisconnectedScreen) {
            return;
        }
        if (minecraft.getConnection() != null) {
            return;
        }
        pending = null;
        String reason = lastDisconnectReason;
        attempt.future.complete(PendingResult.fail(reason != null ? reason : "connection attempt ended"));
    }

    private PendingResult await(CompletableFuture<PendingResult> future, long timeoutMs, String what,
                                RequestControl control) {
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            abandon(control);
            return PendingResult.error("unknown", what + " timed out");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            abandon(control);
            return PendingResult.error("unknown", what + " interrupted");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Reject reject) {
                return PendingResult.error(reject.status, reject.getMessage());
            }
            return PendingResult.error("unknown", what + " failed: " + rootMessage(cause));
        }
    }

    /** Called when a request is abandoned before its reply; clears only that request's waiter. */
    private void abandon(RequestControl control) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        try {
            minecraft.execute(() -> {
                Pending attempt = pending;
                if (attempt == null || attempt.control != control) {
                    return;
                }
                pending = null;
                attempt.future.completeExceptionally(Reject.unknown("request abandoned"));
                if (attempt.kind == Attempt.JOIN && !connected && minecraft.level == null
                        && minecraft.getConnection() != null) {
                    try {
                        minecraft.disconnect(new TitleScreen(), false);
                    } catch (Throwable error) {
                        PxdevClient.LOGGER.debug("pxdev join cleanup failed", error);
                    }
                }
            });
        } catch (Throwable error) {
            PxdevClient.LOGGER.debug("pxdev join cleanup could not be scheduled", error);
        }
    }

    private void cancelViewCapture() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        try {
            minecraft.execute(() -> ViewCapture.cancel(minecraft));
        } catch (Throwable error) {
            PxdevClient.LOGGER.debug("pxdev render cleanup could not be scheduled", error);
        }
    }

    /** Called on the game thread when the request stream for {@code control} closes. */
    void cancel(RequestControl control) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        try {
            minecraft.execute(() -> {
                actions.cancel(control, "request closed");
                Pending attempt = pending;
                if (attempt != null && attempt.control == control) {
                    pending = null;
                    attempt.future.completeExceptionally(Reject.rejected("request cancelled"));
                }
            });
        } catch (Throwable error) {
            PxdevClient.LOGGER.debug("pxdev cancellation could not be scheduled", error);
        }
    }

    long requireConnected() {
        if (!connected) {
            throw Reject.rejected(lastDisconnectReason == null
                    ? "client is not connected; join the run first"
                    : "client is not connected; last disconnect: " + lastDisconnectReason);
        }
        return epoch;
    }

    long requireInWorld() {
        long current = requireConnected();
        Minecraft minecraft = minecraft();
        if (minecraft.level == null || minecraft.player == null) {
            throw Reject.rejected("client is not in a world");
        }
        return current;
    }

    private boolean inWorldFor(long captureEpoch) {
        Minecraft minecraft = Minecraft.getInstance();
        return connected && epoch == captureEpoch && minecraft != null
                && minecraft.level != null && minecraft.player != null;
    }

    void requireEpoch(long expectedEpoch) {
        long current = requireConnected();
        if (current != expectedEpoch) {
            throw Reject.rejected("connection changed; repeat the request");
        }
    }

    Observation observation(String id, Screen screen) {
        Observation observation = observations.get(id);
        if (observation == null) {
            throw Reject.rejected("unknown observation; capture again");
        }
        Minecraft minecraft = minecraft();
        if (!connected || observation.epoch() != epoch) {
            throw Reject.rejected("stale observation: connection changed; capture again");
        }
        if (observation.screen() != screen) {
            throw Reject.rejected("stale observation: screen changed; capture again");
        }
        if (observation.level() != minecraft.level || observation.player() != minecraft.player) {
            throw Reject.rejected("stale observation: world changed; capture again");
        }
        Window window = minecraft.getWindow();
        if (window.getWidth() != observation.framebufferW()
                || window.getHeight() != observation.framebufferH()
                || window.getGuiScaledWidth() != observation.guiW()
                || window.getGuiScaledHeight() != observation.guiH()
                || window.getGuiScale() != observation.guiScale()) {
            throw Reject.rejected("stale observation: viewport changed; capture again");
        }
        if (screen != null && (screen.width != observation.screenW() || screen.height != observation.screenH())) {
            throw Reject.rejected("stale observation: screen resized; capture again");
        }
        return observation;
    }

    Minecraft minecraft() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            throw Reject.unknown("client is not ready");
        }
        return minecraft;
    }

    Screen screen() {
        return Compat.screen(minecraft());
    }

    boolean isConnected() {
        return connected;
    }

    long epoch() {
        return epoch;
    }

    long tick() {
        return tickCounter;
    }

    JsonObject base() {
        JsonObject json = new JsonObject();
        json.addProperty("client", instanceName == null ? "" : instanceName);
        json.addProperty("target", Compat.TARGET);
        return json;
    }

    Reply executed(String action) {
        JsonObject response = base();
        response.addProperty("ok", true);
        response.addProperty("status", "executed");
        response.addProperty("action", action);
        return Reply.json(response);
    }

    <T> T game(Callable<T> task) {
        return onGameThread(task, GAME_TASK_TIMEOUT_MS);
    }

    <T> T game(RequestControl control, Callable<T> task) {
        return game(control, task, GAME_TASK_TIMEOUT_MS);
    }

    <T> T game(RequestControl control, Callable<T> task, long timeoutMillis) {
        return onGameThread(() -> {
            control.throwIfCancelled();
            return task.call();
        }, timeoutMillis);
    }

    <T> T game(RequestControl control, long expectedEpoch, Callable<T> task) {
        return onGameThread(() -> {
            control.throwIfCancelled();
            requireEpoch(expectedEpoch);
            return task.call();
        }, GAME_TASK_TIMEOUT_MS);
    }

    void executeOnGameThread(Runnable task) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) {
            return;
        }
        try {
            minecraft.execute(task);
        } catch (Throwable error) {
            PxdevClient.LOGGER.debug("pxdev game task could not be scheduled", error);
        }
    }

    private <T> T onGameThread(Callable<T> task, long timeoutMillis) {
        Minecraft minecraft = minecraft();
        if (minecraft.isSameThread()) {
            try {
                return task.call();
            } catch (RuntimeException error) {
                throw error;
            } catch (Exception error) {
                throw Reject.unknown(rootMessage(error));
            }
        }

        CompletableFuture<T> future = new CompletableFuture<>();
        AtomicBoolean cancelled = new AtomicBoolean();
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        try {
            minecraft.execute(() -> {
                if (cancelled.get() || System.nanoTime() > deadline) {
                    future.completeExceptionally(Reject.unknown("game thread task expired"));
                    return;
                }
                try {
                    future.complete(task.call());
                } catch (Throwable error) {
                    future.completeExceptionally(error);
                }
            });
        } catch (Throwable error) {
            throw Reject.unknown("cannot schedule game thread task");
        }

        try {
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (ExecutionException error) {
            Throwable cause = error.getCause();
            if (cause instanceof Reject reject) {
                throw reject;
            }
            throw Reject.unknown(rootMessage(cause));
        } catch (TimeoutException error) {
            cancelled.set(true);
            throw Reject.unknown("game thread task timed out");
        } catch (InterruptedException error) {
            cancelled.set(true);
            Thread.currentThread().interrupt();
            throw Reject.unknown("game thread task interrupted");
        }
    }

    private static String endpointOf(Minecraft minecraft) {
        ServerData server = minecraft.getCurrentServer();
        return server == null ? null : server.ip;
    }

    private static String text(Component message) {
        return message == null ? "" : message.getString();
    }

    private static String rootMessage(Throwable error) {
        Throwable current = error;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        String message = current.getMessage();
        return message == null || message.isBlank() ? current.getClass().getSimpleName() : message;
    }

    private enum Attempt {
        JOIN, OPEN
    }

    private record Pending(Attempt kind, String endpoint, RequestControl control,
                           CompletableFuture<PendingResult> future) {
        String describe() {
            return kind == Attempt.JOIN ? "joining" : "opening";
        }
    }

    private record PendingResult(String status, String player, String error) {
        static PendingResult ok(String player) {
            return new PendingResult(null, player, null);
        }

        static PendingResult fail(String error) {
            return new PendingResult("rejected", null, error);
        }

        static PendingResult error(String status, String error) {
            return new PendingResult(status, null, error);
        }
    }

    private record Meta(JsonObject state, ClientLevel level, LocalPlayer player, Screen screen,
                        List<SlotMeta> slots, int guiW, int guiH, int guiScale, int screenW, int screenH) {}

    private record SlotMeta(int index, String item, int count, int guiX, int guiY) {}

    private record RenderPlan(Meta meta, CompletableFuture<NativeImage> image) {}

    private record Capture(int width, int height, int[] pixels, long epoch, JsonObject state,
                           ClientLevel level, LocalPlayer player, Screen screen,
                           int guiW, int guiH, int guiScale, int screenW, int screenH) {}
}
