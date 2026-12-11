package ru.pyxiion.ignis.paperhook;

import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.jar.JarFile;

/**
 * Java agent ({@code -javaagent:ignis-paper-hook.jar}) that instruments Minecraft
 * classes as they load, on whatever (child) class loader defines them.
 *
 * <p>{@code premain} appends the embedded {@code hook-bridge.jar} (containing only
 * {@link HookBridge}) to the bootstrap class loader search path, so instrumented
 * classes and the plugin side share one bootstrap-visible {@code HookBridge}
 * regardless of how Paper loads Minecraft. It then registers a
 * {@link ClassFileTransformer} that chains, in order:
 *
 * <ol>
 *   <li>{@link PlacementTransformer} (built in), then</li>
 *   <li>the category transformers {@code AgentPlayerTransformer},
 *       {@code AgentInteractionTransformer} and {@code AgentEntityTransformer}
 *       (same package), each exposing
 *       {@code public static byte[] transform(String internalClassName, byte[] bytes)}
 *       and returning {@code null} for non-targets.</li>
 * </ol>
 *
 * <p>Category transformers are resolved at agent start. A missing transformer,
 * an invalid static method, or a transformation failure makes
 * {@link #install(BiFunction)} (and the matching placement check) fail with the
 * recorded reasons instead of silently running unhooked.
 */
public final class HookAgent {
    static final String BRIDGE_CLASS = "ru.pyxiion.ignis.paperhook.HookBridge";
    static final String BRIDGE_ENTRY = "ru/pyxiion/ignis/paperhook/HookBridge.class";
    static final String BRIDGE_RESOURCE = "/hook-bridge.jar";

    private static final List<String> CATEGORY_TRANSFORMERS = List.of(
            "ru.pyxiion.ignis.paperhook.AgentPlayerTransformer",
            "ru.pyxiion.ignis.paperhook.AgentInteractionTransformer",
            "ru.pyxiion.ignis.paperhook.AgentEntityTransformer",
            "ru.pyxiion.ignis.paperhook.AgentNetworkTransformer",
            "ru.pyxiion.ignis.paperhook.AgentDisplayTransformer",
            "ru.pyxiion.ignis.paperhook.AgentConnectTransformer");

    /** Transformer failures, in first-recorded order per distinct message. */
    private static final Set<String> FAILURES = ConcurrentHashMap.newKeySet();
    /** Internal names of classes at least one transformer rewrote. */
    private static final Set<String> PATCHED = ConcurrentHashMap.newKeySet();

    private static final List<Method> CATEGORY_METHODS = resolveCategoryTransformers();

    // Kept reachable for the JVM lifetime so the bootstrap search never loses the jar.
    private static JarFile bridgeJarFile;
    private static final ThreadLocal<ClassLoader> TRANSFORM_LOADER = new ThreadLocal<>();

    static ClassLoader transformLoader() { return TRANSFORM_LOADER.get(); }

    private HookAgent() {
    }

    public static void premain(String agentArgs, Instrumentation instrumentation) throws IOException {
        installBridge(instrumentation);
        instrumentation.addTransformer(new OrchestratingTransformer(), false);
    }

    private static void installBridge(Instrumentation instrumentation) throws IOException {
        Path temp = Files.createTempFile("pxignis-hook-bridge-", ".jar");
        temp.toFile().deleteOnExit();
        try (InputStream stream = HookAgent.class.getResourceAsStream(BRIDGE_RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException(
                        "PxIgnis paper hook agent is missing its embedded bootstrap bridge "
                                + BRIDGE_RESOURCE + "; rebuild ignis-paper-hook.jar");
            }
            Files.copy(stream, temp, StandardCopyOption.REPLACE_EXISTING);
        }
        JarFile jar = new JarFile(temp.toFile());
        if (jar.getEntry(BRIDGE_ENTRY) == null) {
            throw new IllegalStateException(
                    "PxIgnis paper hook bridge " + BRIDGE_RESOURCE + " does not contain " + BRIDGE_ENTRY);
        }
        bridgeJarFile = jar;
        instrumentation.appendToBootstrapClassLoaderSearch(jar);
    }

    /**
     * Installs the dispatch handler on the bootstrap {@link HookBridge}. Fails
     * clearly when any transformer recorded a failure, or when the placement hook
     * was not applied: that means {@code BlockItem} was not loaded/transformed yet,
     * or its {@code place}/{@code placeBlock} shape did not match this build.
     */
    public static void install(BiFunction<String, Object[], Object> handler) {
        Objects.requireNonNull(handler, "handler");
        if (!FAILURES.isEmpty()) {
            throw new IllegalStateException(
                    "PxIgnis paper hook transformers failed: " + FAILURES);
        }
        if (!PATCHED.contains(PlacementTransformer.TARGET)) {
            throw new IllegalStateException(
                    "PxIgnis paper hook: BlockItem.place placeBlock hook was not applied ("
                            + PlacementTransformer.TARGET
                            + " not transformed); refusing to install the handler");
        }
        invokeBridge("install", new Class<?>[]{BiFunction.class}, handler);
    }

    /** Removes {@code handler} from the bootstrap {@link HookBridge} if it is installed. */
    public static void uninstall(BiFunction<String, Object[], Object> handler) {
        if (handler != null) {
            invokeBridge("uninstall", new Class<?>[]{BiFunction.class}, handler);
        }
    }

    /** Removes any installed handler from the bootstrap {@link HookBridge}. */
    public static void uninstall() {
        invokeBridge("uninstall", new Class<?>[0]);
    }

    /** Transformer failures recorded so far; empty when every target matched. */
    public static Set<String> failures() {
        return Set.copyOf(FAILURES);
    }

    private static List<Method> resolveCategoryTransformers() {
        List<Method> methods = new ArrayList<>();
        for (String className : CATEGORY_TRANSFORMERS) {
            Class<?> type;
            try {
                // Not initialized: resolving must not run transformer statics early.
                type = Class.forName(className, false, HookAgent.class.getClassLoader());
            } catch (ClassNotFoundException missing) {
                fail(className, "required transformer " + className + " is missing");
                continue;
            }
            Method method;
            try {
                method = type.getMethod("transform", String.class, byte[].class);
            } catch (NoSuchMethodException e) {
                fail(className, className + " is present but has no "
                        + "public static byte[] transform(String, byte[])");
                continue;
            }
            if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != byte[].class) {
                fail(className, className + ".transform is not static byte[] transform(String, byte[])");
                continue;
            }
            // The transformer class itself may be package-private.
            method.trySetAccessible();
            methods.add(method);
        }
        return List.copyOf(methods);
    }

    private static Method bridgeMethod(String name, Class<?>... parameterTypes) {
        Class<?> bridge;
        try {
            // Null loader: HookBridge must come from the bootstrap loader — the copy
            // instrumented Minecraft classes resolve — never a system-loader copy
            // this agent jar might also carry.
            bridge = Class.forName(BRIDGE_CLASS, true, null);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(
                    "PxIgnis paper hook bridge " + BRIDGE_CLASS + " is not bootstrap-visible; "
                            + "was HookAgent.premain run (java -javaagent:ignis-paper-hook.jar)?", e);
        }
        if (bridge.getClassLoader() != null) {
            throw new IllegalStateException(
                    "PxIgnis paper hook bridge " + BRIDGE_CLASS + " was loaded by "
                            + bridge.getClassLoader() + ", not the bootstrap loader");
        }
        try {
            return bridge.getMethod(name, parameterTypes);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException("bootstrap " + BRIDGE_CLASS + " has no " + name + "()", e);
        }
    }

    private static void invokeBridge(String name, Class<?>[] parameterTypes, Object... args) {
        try {
            bridgeMethod(name, parameterTypes).invoke(null, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException("bootstrap HookBridge." + name + " failed", cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("bootstrap HookBridge." + name + " is not accessible", e);
        }
    }

    private static void fail(String internalClassName, String message) {
        if (FAILURES.add(message)) {
            System.err.println("[pxignis-paper-hook] " + message
                    + " [class=" + internalClassName + "]");
        }
    }

    private static final class OrchestratingTransformer implements ClassFileTransformer {
        @Override
        public byte[] transform(Module module, ClassLoader loader, String className,
                                Class<?> classBeingRedefined, ProtectionDomain protectionDomain,
                                byte[] classfileBuffer) {
            if (className == null
                    || className.startsWith("ru/pyxiion/ignis/paperhook/")
                    || className.startsWith("org/objectweb/asm/")
                    || className.startsWith("ru/pyxiion/ignis/paperhook/shaded/")) {
                return null;
            }
            byte[] current = classfileBuffer;
            boolean changed = false;

            try {
                byte[] out = PlacementTransformer.transform(className, current);
                if (out != null) {
                    current = out;
                    changed = true;
                } else if (PlacementTransformer.isTarget(className)) {
                    fail(className, "placement hook did not match exactly one "
                            + "BlockItem.place -> placeBlock invocation");
                }
            } catch (Throwable t) {
                fail(className, "PlacementTransformer threw " + t);
            }

            TRANSFORM_LOADER.set(loader);
            try {
            for (Method method : CATEGORY_METHODS) {
                try {
                    byte[] out = (byte[]) method.invoke(null, className, current);
                    if (out != null) {
                        current = out;
                        changed = true;
                    }
                } catch (InvocationTargetException e) {
                    fail(className, method.getDeclaringClass().getName()
                            + ".transform threw " + e.getCause());
                } catch (Throwable t) {
                    fail(className, method.getDeclaringClass().getName() + ".transform threw " + t);
                }
            }

            } finally {
                TRANSFORM_LOADER.remove();
            }
            if (changed) {
                PATCHED.add(className);
            }
            return changed ? current : null;
        }
    }
}
