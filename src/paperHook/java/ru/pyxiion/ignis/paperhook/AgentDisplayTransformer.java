package ru.pyxiion.ignis.paperhook;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.function.Consumer;

/**
 * Java-agent hooks for virtual display entities and their passenger packets. Virtual displays
 * exist only on the client, so Paper's entity events never see them; these hooks mirror the
 * Fabric mixins that intercept the same call sites.
 *
 * <ul>
 *   <li>{@code display.interact} — head of
 *       {@code ServerGamePacketListenerImpl.handleInteract(ServerboundInteractPacket)}.
 *       Args: {@code [listener, packet]}. Mirrors Fabric {@code DisplayInteractMixin} at
 *       {@code @At("HEAD")}: the handler checks {@code DisplayManager.isVirtual(packet.entityId())},
 *       requeues to the server thread with {@code PacketUtils.ensureRunningOnSameThread} (which
 *       throws on the first, network-thread pass exactly like vanilla) and dispatches the click.
 *       {@link Boolean#FALSE} returns before vanilla resolves the entity; a non-virtual id is
 *       allowed through untouched.</li>
 *   <li>{@code display.attack} — head of
 *       {@code ServerGamePacketListenerImpl.handleAttack(ServerboundAttackPacket)}. Args:
 *       {@code [listener, packet]}; same contract, with no hand.</li>
 *   <li>{@code display.passengers} — before the final {@code RETURN} of
 *       {@code ClientboundSetPassengersPacket(Entity)}. Args: {@code [vehicleId, int[] passengers]}.
 *       The handler returns the array to send, with the virtual passengers of that vehicle
 *       appended, or {@code null} to keep the vanilla list. Mirrors Fabric
 *       {@code SetPassengersPacketMixin}: without it the next real mount/dismount packet would
 *       replace the client's passenger list and knock the virtual displays off.</li>
 * </ul>
 *
 * <p>Injected code calls the bootstrap-visible
 * {@code ru.pyxiion.ignis.paperhook.HookBridge.dispatch(String, Object[]): Object};
 * {@code null} allows, {@link Boolean#FALSE} cancels. Handler exceptions propagate to the
 * injected site, so the installed handler must not let any escape; the transformer itself
 * never throws (any failure returns {@code null}, leaving the class unmodified).
 *
 * <p>Frames: {@code ServerGamePacketListenerImpl} has a dense StackMapTable, so this
 * transformer recomputes frames with {@link HookClassWriter}, resolving common supertypes
 * from the defining loader's class resources (no Minecraft class is loaded here).
 */
public final class AgentDisplayTransformer implements Opcodes {

    private static final String LISTENER_CLASS = "net/minecraft/server/network/ServerGamePacketListenerImpl";
    private static final String PASSENGERS_CLASS = "net/minecraft/network/protocol/game/ClientboundSetPassengersPacket";
    private static final String INTERACT_PACKET = "net/minecraft/network/protocol/game/ServerboundInteractPacket";
    private static final String ATTACK_PACKET = "net/minecraft/network/protocol/game/ServerboundAttackPacket";
    private static final String INTERACT_DESC = "(L" + INTERACT_PACKET + ";)V";
    private static final String ATTACK_DESC = "(L" + ATTACK_PACKET + ";)V";
    private static final String PASSENGERS_INIT_DESC = "(Lnet/minecraft/world/entity/Entity;)V";

    private static final String BRIDGE_CLASS = "ru/pyxiion/ignis/paperhook/HookBridge";
    private static final String BRIDGE_DESC = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";

    private AgentDisplayTransformer() {
    }

    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        String className = internalClassName == null ? null : internalClassName.replace('.', '/');
        boolean listener = LISTENER_CLASS.equals(className);
        boolean passengers = PASSENGERS_CLASS.equals(className);
        if (className != null && !listener && !passengers) {
            return null;
        }
        try {
            ClassReader reader = new ClassReader(bytes);
            if (className == null) {
                listener = LISTENER_CLASS.equals(reader.getClassName());
                passengers = PASSENGERS_CLASS.equals(reader.getClassName());
                if (!listener && !passengers) {
                    return null;
                }
            } else if (!className.equals(reader.getClassName())) {
                return null;
            }
            int[] injected = {0};
            boolean isListener = listener;
            ClassWriter writer = new HookClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (mv == null) {
                        return null;
                    }
                    if (isListener) {
                        if ("handleInteract".equals(name) && INTERACT_DESC.equals(descriptor)) {
                            return headHook(mv, "display.interact", injected, aload(0), aload(1));
                        }
                        if ("handleAttack".equals(name) && ATTACK_DESC.equals(descriptor)) {
                            return headHook(mv, "display.attack", injected, aload(0), aload(1));
                        }
                        return mv;
                    }
                    if (!"<init>".equals(name) || !PASSENGERS_INIT_DESC.equals(descriptor)) {
                        return mv;
                    }
                    return new MethodVisitor(Opcodes.ASM9, mv) {
                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode == RETURN) {
                                // this.passengers = HookBridge.passengers(this.vehicle, this.passengers)
                                mv.visitVarInsn(ALOAD, 0);
                                mv.visitVarInsn(ALOAD, 0);
                                mv.visitFieldInsn(GETFIELD, PASSENGERS_CLASS, "vehicle", "I");
                                mv.visitVarInsn(ALOAD, 0);
                                mv.visitFieldInsn(GETFIELD, PASSENGERS_CLASS, "passengers", "[I");
                                mv.visitMethodInsn(INVOKESTATIC, BRIDGE_CLASS, "passengers",
                                        "(I[I)[I", false);
                                mv.visitFieldInsn(PUTFIELD, PASSENGERS_CLASS, "passengers", "[I");
                                injected[0]++;
                            }
                            super.visitInsn(opcode);
                        }
                    };
                }
            };
            reader.accept(visitor, ClassReader.EXPAND_FRAMES);
            if (injected[0] != (passengers ? 1 : 2)) {
                throw new IllegalStateException("Missing display hooks in " + reader.getClassName()
                        + ": expected " + (passengers ? 1 : 2) + ", found " + injected[0]);
            }
            return writer.toByteArray();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    /** Method-head cancellable hook: dispatch, and on {@link Boolean#FALSE} return immediately. */
    @SafeVarargs
    private static MethodVisitor headHook(MethodVisitor mv, String hook, int[] injected,
                                          Consumer<MethodVisitor>... args) {
        return new MethodVisitor(Opcodes.ASM9, mv) {
            @Override
            public void visitCode() {
                super.visitCode();
                emitDispatch(this, hook, args);
                this.visitFieldInsn(GETSTATIC, "java/lang/Boolean", "FALSE", "Ljava/lang/Boolean;");
                Label allow = new Label();
                this.visitJumpInsn(IF_ACMPNE, allow);
                this.visitInsn(RETURN);
                this.visitLabel(allow);
                injected[0]++;
            }
        };
    }

    /** Emits {@code HookBridge.dispatch(hook, new Object[]{args...})} leaving the result on the stack. */
    @SafeVarargs
    private static void emitDispatch(MethodVisitor mv, String hook, Consumer<MethodVisitor>... args) {
        mv.visitLdcInsn(hook);
        mv.visitIntInsn(BIPUSH, args.length);
        mv.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        for (int i = 0; i < args.length; i++) {
            mv.visitInsn(DUP);
            mv.visitIntInsn(BIPUSH, i);
            args[i].accept(mv);
            mv.visitInsn(AASTORE);
        }
        mv.visitMethodInsn(INVOKESTATIC, BRIDGE_CLASS, "dispatch", BRIDGE_DESC, false);
    }

    private static Consumer<MethodVisitor> aload(int slot) {
        return mv -> mv.visitVarInsn(ALOAD, slot);
    }
}
