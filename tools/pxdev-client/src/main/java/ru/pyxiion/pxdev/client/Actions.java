package ru.pyxiion.pxdev.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import ru.pyxiion.pxdev.client.mixin.KeyMappingAccessor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * All action requests run through one worker and one game-thread queue. Held input is driven by client ticks and
 * released on completion, timeout, disconnect, a context change or the request stream closing; no game-thread call
 * waits for the socket.
 */
final class Actions {
    private static final int MAX_TICKS = 100;
    private static final int MAX_STEPS = 32;
    private static final int MAX_TEXT = 256;
    private static final long MAX_HOLD_MS = 6_000L;
    private static final long WORKER_TIMEOUT_MS = 7_500L;

    private final Bridge bridge;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "pxdev-actions");
        thread.setDaemon(true);
        return thread;
    });

    /** Game-thread only. */
    private HeldAction held;

    Actions(Bridge bridge) {
        this.bridge = bridge;
    }

    Reply handle(JsonObject request, RequestControl control) {
        String action = Wire.string(request, "action");
        long requestEpoch;
        try {
            requestEpoch = bridge.requireInWorld();
        } catch (Reject reject) {
            return Reply.error(reject.status, reject.getMessage());
        }

        Future<Reply> future = worker.submit(() -> {
            if (control.cancelled()) {
                return Reply.error("rejected", "request cancelled");
            }
            return switch (action) {
                case "look" -> look(control, requestEpoch, request);
                case "move" -> move(control, requestEpoch, request);
                case "use" -> oneShot(control, requestEpoch, "use");
                case "attack" -> oneShot(control, requestEpoch, "attack");
                case "scroll" -> scroll(control, requestEpoch, request);
                case "click" -> click(control, requestEpoch, request);
                case "text" -> text(control, requestEpoch, request);
                case "key" -> key(control, requestEpoch, request);
                case "command" -> command(control, requestEpoch, request);
                default -> throw Reject.rejected("unknown action '" + action + "'");
            };
        });

        try {
            return future.get(WORKER_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            control.cancel();
            bridge.cancel(control);
            return Reply.error("unknown", "action did not complete in time");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Reply.error("unknown", "action interrupted");
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof Reject reject) {
                return Reply.error(reject.status, reject.getMessage());
            }
            PxdevClient.LOGGER.warn("pxdev action '{}' failed", action, cause);
            return Reply.error("unknown", "action failed");
        }
    }

    void tick(Minecraft minecraft) {
        HeldAction action = held;
        if (action != null) {
            action.tick(bridge, minecraft);
        }
    }

    /** Game-thread only. */
    void cancel(RequestControl control, String reason) {
        HeldAction action = held;
        if (action != null && action.control == control) {
            action.cancel(bridge, reason);
        }
    }

    /** Game-thread only; used when the connection itself goes away. */
    void cancelAll(String reason) {
        HeldAction action = held;
        if (action != null) {
            action.cancel(bridge, reason);
        }
    }

    private Reply look(RequestControl control, long requestEpoch, JsonObject request) {
        double yaw = Wire.number(request, "yaw");
        double pitch = Wire.number(request, "pitch");
        if (!Double.isFinite(yaw) || !Double.isFinite(pitch)) {
            throw Reject.rejected("yaw and pitch must be finite");
        }
        if (pitch < -90.0 || pitch > 90.0) {
            throw Reject.rejected("pitch must be within -90..90 degrees");
        }

        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            LocalPlayer player = minecraft.player;
            if (player == null) {
                throw Reject.rejected("no player is in the world");
            }
            player.setYRot((float) yaw);
            player.setYHeadRot((float) yaw);
            player.setXRot((float) pitch);
            return null;
        });
        return bridge.executed("look");
    }

    private Reply move(RequestControl control, long requestEpoch, JsonObject request) {
        String direction = Wire.string(request, "direction");
        int ticks = Wire.integer(request, "ticks");
        if (!isDirection(direction)) {
            throw Reject.rejected("unknown direction '" + direction + "'");
        }
        if (ticks < 0 || ticks > MAX_TICKS) {
            throw Reject.rejected("ticks must be within 0.." + MAX_TICKS);
        }
        if (ticks == 0) {
            bridge.game(control, requestEpoch, () -> {
                Minecraft minecraft = bridge.minecraft();
                if (minecraft.player == null) {
                    throw Reject.rejected("no player is in the world");
                }
                if (bridge.screen() != null) {
                    throw Reject.rejected("move requires no open screen");
                }
                if (Compat.overlay(minecraft) != null) {
                    throw Reject.rejected("an overlay is active");
                }
                return null;
            });
            return bridge.executed("move");
        }

        return hold(control, requestEpoch, "move", ticks, minecraft -> switch (direction) {
            case "forward" -> minecraft.options.keyUp;
            case "back" -> minecraft.options.keyDown;
            case "left" -> minecraft.options.keyLeft;
            case "right" -> minecraft.options.keyRight;
            default -> throw Reject.rejected("unknown direction '" + direction + "'");
        });
    }

    private Reply oneShot(RequestControl control, long requestEpoch, String action) {
        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            if (minecraft.player == null || minecraft.level == null) {
                throw Reject.rejected("no player is in the world");
            }
            if (bridge.screen() != null) {
                throw Reject.rejected(action + " requires no open screen");
            }
            if (Compat.overlay(minecraft) != null) {
                throw Reject.rejected("an overlay is active");
            }
            KeyMapping mapping = "use".equals(action) ? minecraft.options.keyUse : minecraft.options.keyAttack;
            if (mapping.isUnbound()) {
                throw Reject.rejected("the " + action + " key is unbound");
            }
            InputConstants.Key key = ((KeyMappingAccessor) mapping).pxdev$key();
            KeyMapping.click(key);
            return null;
        });
        return bridge.executed(action);
    }

    private Reply hold(RequestControl control, long requestEpoch, String action, int ticks,
                       Function<Minecraft, KeyMapping> selector) {
        CompletableFuture<HeldResult> done = new CompletableFuture<>();
        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            if (minecraft.player == null || minecraft.level == null) {
                throw Reject.rejected("no player is in the world");
            }
            if (bridge.screen() != null) {
                throw Reject.rejected(action + " requires no open screen");
            }
            if (Compat.overlay(minecraft) != null) {
                throw Reject.rejected("an overlay is active");
            }
            if (held != null) {
                throw Reject.rejected("another input action is running");
            }
            HeldAction state = new HeldAction(this, control, selector.apply(minecraft), ticks, requestEpoch,
                    minecraft.level, minecraft.player, bridge.tick(), System.nanoTime(), done);
            held = state;
            state.start();
            return null;
        });

        HeldResult result;
        long wait = Math.min(MAX_HOLD_MS + 1_000L, ticks * 100L + 2_000L);
        try {
            result = done.get(wait, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            bridge.executeOnGameThread(() -> cancel(control, "input timed out"));
            return Reply.error("unknown", action + " did not complete in time");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            bridge.executeOnGameThread(() -> cancel(control, "input interrupted"));
            return Reply.error("unknown", "action interrupted");
        } catch (ExecutionException ex) {
            return Reply.error("unknown", "action failed");
        }
        if (result.error != null) {
            return Reply.error(result.status, result.error);
        }
        return bridge.executed(action);
    }

    private Reply scroll(RequestControl control, long requestEpoch, JsonObject request) {
        int steps = Wire.integer(request, "steps");
        if (steps == 0 || steps > MAX_STEPS || steps < -MAX_STEPS) {
            throw Reject.rejected("steps must be non-zero and within -" + MAX_STEPS + ".." + MAX_STEPS);
        }
        String observationId = Wire.optionalString(request, "observation");
        Integer x = Wire.optionalInteger(request, "x");
        Integer y = Wire.optionalInteger(request, "y");

        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            if (Compat.overlay(minecraft) != null) {
                throw Reject.rejected("an overlay is active");
            }
            Screen screen = bridge.screen();
            if (screen == null) {
                if (minecraft.player == null) {
                    throw Reject.rejected("no player is in the world");
                }
                Compat.scroll(minecraft, steps);
                return null;
            }
            if (observationId == null || x == null || y == null) {
                throw Reject.rejected("screen scroll needs observation, x and y");
            }
            Observation observation = bridge.observation(observationId, screen);
            screen.mouseScrolled(observation.guiX(x), observation.guiY(y), 0.0, steps);
            screen.afterMouseAction();
            return null;
        });
        return bridge.executed("scroll");
    }

    private Reply click(RequestControl control, long requestEpoch, JsonObject request) {
        String observationId = Wire.string(request, "observation");
        int x = Wire.integer(request, "x");
        int y = Wire.integer(request, "y");
        String buttonName = Wire.optionalString(request, "button");
        if (buttonName == null) {
            buttonName = "left";
        }
        if (!"left".equals(buttonName) && !"right".equals(buttonName)) {
            throw Reject.rejected("button must be 'left' or 'right'");
        }
        int button = Compat.mouseButton(buttonName);

        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            if (Compat.overlay(minecraft) != null) {
                throw Reject.rejected("an overlay is active");
            }
            Screen screen = bridge.screen();
            if (screen == null) {
                throw Reject.rejected("there is no open screen to click");
            }
            Observation observation = bridge.observation(observationId, screen);
            MouseButtonInfo buttonInfo = new MouseButtonInfo(button, 0);
            MouseButtonEvent event = new MouseButtonEvent(observation.guiX(x), observation.guiY(y), buttonInfo);
            screen.mouseClicked(event, false);
            screen.mouseReleased(event);
            screen.afterMouseAction();
            return null;
        });
        return bridge.executed("click");
    }

    private Reply text(RequestControl control, long requestEpoch, JsonObject request) {
        String observationId = Wire.string(request, "observation");
        String value = Wire.string(request, "text");
        if (value.isEmpty()) {
            throw Reject.rejected("text must not be empty");
        }
        if (value.codePointCount(0, value.length()) > MAX_TEXT) {
            throw Reject.rejected("text is longer than " + MAX_TEXT + " characters");
        }

        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            if (Compat.overlay(minecraft) != null) {
                throw Reject.rejected("an overlay is active");
            }
            Screen screen = bridge.screen();
            if (screen == null) {
                throw Reject.rejected("there is no open screen");
            }
            bridge.observation(observationId, screen);
            for (int index = 0; index < value.length(); ) {
                int codepoint = value.codePointAt(index);
                Compat.charTyped(screen, codepoint);
                index += Character.charCount(codepoint);
            }
            screen.afterKeyboardAction();
            return null;
        });
        return bridge.executed("text");
    }

    private Reply key(RequestControl control, long requestEpoch, JsonObject request) {
        String observationId = Wire.string(request, "observation");
        String keyName = Wire.string(request, "key");
        int keyCode = switch (keyName) {
            case "enter" -> InputConstants.KEY_RETURN;
            case "escape" -> InputConstants.KEY_ESCAPE;
            case "tab" -> InputConstants.KEY_TAB;
            case "backspace" -> InputConstants.KEY_BACKSPACE;
            case "delete" -> InputConstants.KEY_DELETE;
            case "up" -> InputConstants.KEY_UP;
            case "down" -> InputConstants.KEY_DOWN;
            case "left" -> InputConstants.KEY_LEFT;
            case "right" -> InputConstants.KEY_RIGHT;
            default -> throw Reject.rejected("unknown key '" + keyName + "'");
        };

        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            if (Compat.overlay(minecraft) != null) {
                throw Reject.rejected("an overlay is active");
            }
            Screen screen = bridge.screen();
            if (screen == null) {
                throw Reject.rejected("there is no open screen");
            }
            bridge.observation(observationId, screen);
            KeyEvent event = new KeyEvent(keyCode, 0, 0);
            screen.keyPressed(event);
            screen.keyReleased(event);
            screen.afterKeyboardAction();
            return null;
        });
        return bridge.executed("key");
    }

    private Reply command(RequestControl control, long requestEpoch, JsonObject request) {
        String value = Wire.string(request, "text");
        if (value.isEmpty()) {
            throw Reject.rejected("command must not be empty");
        }
        if (value.startsWith("/")) {
            throw Reject.rejected("command text must not start with '/'");
        }
        if (value.codePointCount(0, value.length()) > MAX_TEXT
                || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw Reject.rejected("command text is invalid");
        }

        bridge.game(control, requestEpoch, () -> {
            Minecraft minecraft = bridge.minecraft();
            ClientPacketListener connection = minecraft.getConnection();
            if (connection == null || minecraft.player == null) {
                throw Reject.rejected("client is not connected");
            }
            connection.sendCommand(value);
            return null;
        });
        return bridge.executed("command");
    }

    private static boolean isDirection(String direction) {
        return "forward".equals(direction) || "back".equals(direction)
                || "left".equals(direction) || "right".equals(direction);
    }

    private record HeldResult(String status, String error) {}

    private static final class HeldAction {
        private final Actions owner;
        private final RequestControl control;
        private final KeyMapping key;
        private final int ticks;
        private final long epoch;
        private final ClientLevel level;
        private final LocalPlayer player;
        private final long startTick;
        private final long startedNanos;
        private final CompletableFuture<HeldResult> done;
        private boolean finished;

        HeldAction(Actions owner, RequestControl control, KeyMapping key, int ticks, long epoch, ClientLevel level,
                   LocalPlayer player, long startTick, long startedNanos, CompletableFuture<HeldResult> done) {
            this.owner = owner;
            this.control = control;
            this.key = key;
            this.ticks = ticks;
            this.epoch = epoch;
            this.level = level;
            this.player = player;
            this.startTick = startTick;
            this.startedNanos = startedNanos;
            this.done = done;
        }

        void start() {
            key.setDown(true);
        }

        void tick(Bridge bridge, Minecraft minecraft) {
            if (finished) {
                return;
            }
            if (control.cancelled()) {
                cancel(bridge, "request closed");
                return;
            }
            if (!bridge.isConnected() || bridge.epoch() != epoch
                    || minecraft.level != level || minecraft.player != player) {
                cancel(bridge, "connection changed");
                return;
            }
            if (bridge.screen() != null) {
                cancel(bridge, "screen opened");
                return;
            }
            if (Compat.overlay(minecraft) != null) {
                cancel(bridge, "overlay opened");
                return;
            }
            if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos) > MAX_HOLD_MS) {
                cancel(bridge, "input timed out");
                return;
            }
            if (bridge.tick() - startTick >= ticks) {
                complete(new HeldResult("executed", null));
            }
        }

        void cancel(Bridge bridge, String reason) {
            if (finished) {
                return;
            }
            long applied = bridge.tick() - startTick;
            complete(new HeldResult(applied > 0 ? "unknown" : "rejected", reason));
        }

        private void complete(HeldResult result) {
            if (finished) {
                return;
            }
            finished = true;
            key.setDown(false);
            if (owner.held == this) {
                owner.held = null;
            }
            done.complete(result);
        }
    }
}
