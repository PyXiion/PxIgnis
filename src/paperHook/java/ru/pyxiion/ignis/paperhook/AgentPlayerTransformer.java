package ru.pyxiion.ignis.paperhook;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Java-agent transformer injecting the two PxIgnis hooks that have no Paper API equivalent.
 * Signatures verified against the Paper 26.3 mapped server jar:
 *
 * <ul>
 *   <li>{@code entity.tick} — tail of {@code Entity.baseTick()V}: injected immediately before
 *       every {@code RETURN}, so a multi-return overload still fires exactly once per call.
 *       Args: {@code [entity]} ({@code this}). Mirrors the Fabric {@code EntityMixin} {@code @At("TAIL")}
 *       injection; the bridge does the movement snapshot and player/region filtering.</li>
 *   <li>{@code player.custom_click} — head of
 *       {@code ServerCommonPacketListenerImpl.handleCustomClickAction(ServerboundCustomClickActionPacket)V}:
 *       injected at method entry. Args: {@code [listener, packet]} ({@code this}, arg 0).
 *       Mirrors the Fabric {@code ServerCommonPacketListenerMixin} {@code @At("HEAD")} injection.</li>
 * </ul>
 *
 * <p>Injected code calls the bootstrap-visible
 * {@code ru.pyxiion.ignis.paperhook.HookBridge.dispatch(String, Object[]): Object}
 * ({@code (Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;}). The return value is always
 * popped: {@code null} means "continue" and any non-null value also continues (neither hook is
 * cancellable). {@code HookBridge.dispatch} propagates handler exceptions to the injected site, so
 * the installed handler must not let any escape; the transformer itself never throws (any failure
 * returns {@code null}, leaving the class unmodified).
 *
 * <p>Threading: the {@code player.custom_click} injection fires on the network thread first and
 * again on the server thread after vanilla re-queues the packet
 * ({@code PacketUtils.ensureRunningOnSameThread} schedules then throws). The bridge must drop
 * non-server-thread calls, exactly like the Fabric mixin's {@code isSameThread} guard, and must
 * filter to the game listener: {@code this} may be a configuration-phase listener, which extends
 * the same class and inherits this method (the game listener does not override it).
 *
 * <p>Classloaders and frames: this class references Minecraft and {@code HookBridge} only by
 * internal name strings, so the agent loader never loads them during transformation (no circular
 * classloading). {@code COMPUTE_FRAMES} is deliberately not used: computing frames needs a
 * classloader that can see the target class (Paper's server loader), which this loader cannot,
 * and the ABI provides none. The injections are branchless, allocate no locals and are stack-neutral,
 * so the original {@code StackMapTable} frames stay valid verbatim; {@code COMPUTE_MAXS} only
 * repairs {@code max_stack}. {@code HookBridge} itself must sit on the bootstrap classpath
 * (appended by the agent) so classes from any defining loader can resolve the static call.
 *
 * <p>Stateless and thread-safe. Non-target classes, name/byte mismatches and unparseable input
 * all return {@code null}. Requires an ASM new enough for the target class-file version
 * (Paper 26.3 is class-file 69 / Java 25, i.e. ASM 9.8+).
 */
public final class AgentPlayerTransformer implements Opcodes {

    private static final String ENTITY_CLASS = "net/minecraft/world/entity/Entity";
    private static final String BASE_TICK_DESC = "()V";
    private static final String LISTENER_CLASS = "net/minecraft/server/network/ServerCommonPacketListenerImpl";
    private static final String CUSTOM_CLICK_DESC =
            "(Lnet/minecraft/network/protocol/common/ServerboundCustomClickActionPacket;)V";
    private static final String HOOK_ENTITY_TICK = "entity.tick";
    private static final String HOOK_CUSTOM_CLICK = "player.custom_click";
    private static final String BRIDGE_CLASS = "ru/pyxiion/ignis/paperhook/HookBridge";
    private static final String BRIDGE_DESC = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";

    private AgentPlayerTransformer() {
    }

    /**
     * @return transformed bytes for the two target classes, or {@code null} for anything else
     *         A target with a missing hook fails the transformation.
     */
    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        String className = internalClassName == null ? null : internalClassName.replace('.', '/');
        boolean entity = ENTITY_CLASS.equals(className);
        boolean listener = LISTENER_CLASS.equals(className);
        if (className != null && !entity && !listener) {
            return null;
        }
        try {
            ClassReader reader = new ClassReader(bytes);
            if (className == null) {
                entity = ENTITY_CLASS.equals(reader.getClassName());
                listener = LISTENER_CLASS.equals(reader.getClassName());
                if (!entity && !listener) {
                    return null;
                }
            } else if (!className.equals(reader.getClassName())) {
                return null;
            }
            boolean[] injected = {false};
            boolean isEntity = entity;
            // COMPUTE_MAXS only, no COMPUTE_FRAMES: see class javadoc.
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (mv == null) {
                        return null;
                    }
                    if (isEntity) {
                        if (!"baseTick".equals(name) || !BASE_TICK_DESC.equals(descriptor)) {
                            return mv;
                        }
                        return new MethodVisitor(Opcodes.ASM9, mv) {
                            @Override
                            public void visitInsn(int opcode) {
                                if (opcode == RETURN) {
                                    emitDispatch(this, HOOK_ENTITY_TICK, 0);
                                    injected[0] = true;
                                }
                                super.visitInsn(opcode);
                            }
                        };
                    }
                    if (!"handleCustomClickAction".equals(name) || !CUSTOM_CLICK_DESC.equals(descriptor)) {
                        return mv;
                    }
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            emitDispatch(this, HOOK_CUSTOM_CLICK, 0, 1);
                            injected[0] = true;
                        }
                    };
                }
            };
            reader.accept(visitor, 0);
            if (!injected[0]) throw new IllegalStateException("Missing player hook in " + className);
            return writer.toByteArray();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    /** Emits {@code HookBridge.dispatch(hook, new Object[]{locals...})} and pops the result. Stack-neutral. */
    private static void emitDispatch(MethodVisitor mv, String hook, int... locals) {
        mv.visitLdcInsn(hook);
        mv.visitIntInsn(BIPUSH, locals.length);
        mv.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        for (int i = 0; i < locals.length; i++) {
            mv.visitInsn(DUP);
            mv.visitInsn(ICONST_0 + i);
            mv.visitVarInsn(ALOAD, locals[i]);
            mv.visitInsn(AASTORE);
        }
        mv.visitMethodInsn(INVOKESTATIC, BRIDGE_CLASS, "dispatch", BRIDGE_DESC, false);
        mv.visitInsn(POP);
    }
}
