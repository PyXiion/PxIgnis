package ru.pyxiion.ignis.paperhook;

import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

/**
 * Bootstrap-visible dispatch point for instrumented Minecraft classes.
 *
 * <p>This class is packaged alone into the nested {@code hook-bridge.jar} inside the
 * agent jar and appended to the bootstrap class loader search path at premain, so
 * classes defined by any (child) class loader resolve this single bootstrap copy.
 * It must depend only on the JDK: no ASM, no Minecraft, no agent classes.
 *
 * <p>Dispatch contract: {@link #dispatch(String, Object[])} returns {@code null} when
 * no handler is installed (allow). A handler may return {@code null} or
 * {@link Boolean#TRUE} to allow, or {@link Boolean#FALSE} to deny where the hook site
 * interprets the result that way. Handler exceptions propagate to the caller.
 */
public final class HookBridge {
    private static final AtomicReference<BiFunction<String, Object[], Object>> HANDLER =
            new AtomicReference<>();

    private HookBridge() {
    }

    /** Calls the installed handler, or returns {@code null} (allow) when none is installed. */
    public static Object dispatch(String name, Object[] args) {
        BiFunction<String, Object[], Object> handler = HANDLER.get();
        return handler == null ? null : handler.apply(name, args);
    }

    /**
     * Installs the handler. Fails if one is already installed; uninstall first to replace it.
     */
    public static void install(BiFunction<String, Object[], Object> handler) {
        Objects.requireNonNull(handler, "handler");
        if (!HANDLER.compareAndSet(null, handler)) {
            throw new IllegalStateException("PxIgnis paper hook handler is already installed");
        }
    }

    /** Removes {@code handler} if it is the installed one. */
    public static void uninstall(BiFunction<String, Object[], Object> handler) {
        if (handler != null) {
            HANDLER.compareAndSet(handler, null);
        }
    }

    /** Removes any installed handler. */
    public static void uninstall() {
        HANDLER.set(null);
    }

    /**
     * Passenger merge for the {@code display.passengers} hook: returns the array the
     * {@code ClientboundSetPassengersPacket} constructor stores, or the vanilla one when
     * the handler has nothing to add.
     */
    public static int[] passengers(int vehicle, int[] current) {
        Object merged = dispatch("display.passengers", new Object[]{vehicle, current});
        return merged instanceof int[] array ? array : current;
    }

    /** Guard test for the {@code BlockItem.place} placement hook. */
    public static boolean blockPlaceAllowed(Object context, Object state) {
        return !Boolean.FALSE.equals(dispatch("block.place", new Object[]{context, state}));
    }

    /**
     * Bootstrap for the {@code ignisPlaceBlock} invokedynamic emitted by
     * {@link PlacementTransformer} in place of the {@code BlockItem.placeBlock} call.
     * The call-site stack shape is unchanged, so the original
     * {@code StackMapTable} frames stay valid: allow runs the original virtual call,
     * deny returns {@code false} without touching it.
     */
    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType site)
            throws ReflectiveOperationException {
        MethodHandle original = caller.findVirtual(
                caller.lookupClass(), "placeBlock", site.dropParameterTypes(0, 1));
        MethodHandle test = MethodHandles.lookup()
                .findStatic(HookBridge.class, "blockPlaceAllowed",
                        MethodType.methodType(boolean.class, Object.class, Object.class))
                .asType(MethodType.methodType(
                        boolean.class, site.parameterType(1), site.parameterType(2)));
        test = MethodHandles.dropArguments(test, 0, site.parameterType(0));
        MethodHandle denied = MethodHandles.dropArguments(
                MethodHandles.constant(boolean.class, false), 0, site.parameterList());
        return new ConstantCallSite(MethodHandles.guardWithTest(test, original, denied));
    }
}
