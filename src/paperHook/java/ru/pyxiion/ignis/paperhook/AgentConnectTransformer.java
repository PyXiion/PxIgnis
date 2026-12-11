package ru.pyxiion.ignis.paperhook;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Java-agent hooks for the configuration-phase connection gate ({@code player.connect} and
 * pre-join dialogs), mirroring the Fabric {@code ServerConfigurationPacketListenerMixin} and
 * the configuration branches of {@code ServerCommonPacketListenerMixin}.
 *
 * <ul>
 *   <li>{@code player.connect} — before the last {@code RETURN} of the private
 *       {@code ServerConfigurationPacketListenerImpl.addOptionalTasks()V}: the gate task is
 *       appended after vanilla's optional tasks and ahead of spawn preparation. Args:
 *       {@code [listener, server, configurationTasks, profile, language]}.</li>
 *   <li>{@code player.connect_disconnect} — head of
 *       {@code ServerConfigurationPacketListenerImpl.onDisconnect(DisconnectionDetails)V}:
 *       forgets the gate of a client that left during configuration. Args:
 *       {@code [listener, server]}.</li>
 *   <li>{@code player.config_pong} — head of
 *       {@code ServerCommonPacketListenerImpl.handlePong(ServerboundPongPacket)V}: completes a
 *       pending kick once the client acknowledged the cleared dialog. Args:
 *       {@code [listener, server, packet]}.</li>
 * </ul>
 *
 * <p>All three are notifications: the dispatch result is popped and vanilla continues. The
 * injections are branchless and stack-neutral, so the original stack map frames stay valid;
 * {@code COMPUTE_MAXS} only repairs {@code max_stack}.
 */
public final class AgentConnectTransformer implements Opcodes {

    private static final String CONFIG_LISTENER =
            "net/minecraft/server/network/ServerConfigurationPacketListenerImpl";
    private static final String COMMON_LISTENER =
            "net/minecraft/server/network/ServerCommonPacketListenerImpl";
    private static final String SERVER = "net/minecraft/server/MinecraftServer";
    private static final String CLIENT_INFORMATION = "net/minecraft/server/level/ClientInformation";
    private static final String PONG_PACKET =
            "net/minecraft/network/protocol/common/ServerboundPongPacket";
    private static final String DISCONNECT_DETAILS = "net/minecraft/network/DisconnectionDetails";

    private static final String BRIDGE = "ru/pyxiion/ignis/paperhook/HookBridge";
    private static final String DISPATCH_DESC = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";

    private AgentConnectTransformer() {
    }

    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        String className = internalClassName == null ? null : internalClassName.replace('.', '/');
        boolean config = CONFIG_LISTENER.equals(className);
        boolean common = COMMON_LISTENER.equals(className);
        if (className != null && !config && !common) {
            return null;
        }
        try {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            if (className == null) {
                config = CONFIG_LISTENER.equals(node.name);
                common = COMMON_LISTENER.equals(node.name);
                if (!config && !common) {
                    return null;
                }
            } else if (!className.equals(node.name)) {
                return null;
            }
            int injected = 0;
            if (config) {
                injected += tailHook(node, "addOptionalTasks", "()V",
                        dispatch("player.connect",
                                aload(0),
                                field(COMMON_LISTENER, "server", "L" + SERVER + ";"),
                                field(CONFIG_LISTENER, "configurationTasks", "Ljava/util/Queue;"),
                                invoke(CONFIG_LISTENER, "playerProfile", "()Lcom/mojang/authlib/GameProfile;"),
                                language()));
                injected += headHook(node, "onDisconnect", "(L" + DISCONNECT_DETAILS + ";)V",
                        dispatch("player.connect_disconnect",
                                aload(0),
                                field(COMMON_LISTENER, "server", "L" + SERVER + ";")));
                if (injected != 2) {
                    throw new IllegalStateException("Missing connect hooks in " + node.name
                            + ": expected 2, found " + injected);
                }
            } else {
                injected += headHook(node, "handlePong", "(L" + PONG_PACKET + ";)V",
                        dispatch("player.config_pong",
                                aload(0),
                                field(COMMON_LISTENER, "server", "L" + SERVER + ";"),
                                aload(1)));
                if (injected != 1) {
                    throw new IllegalStateException("Missing connect hooks in " + node.name
                            + ": expected 1, found " + injected);
                }
            }
            ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            return writer.toByteArray();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    private static int headHook(ClassNode node, String name, String descriptor, InsnList code) {
        MethodNode method = find(node, name, descriptor);
        if (method == null) {
            return 0;
        }
        method.instructions.insert(code);
        return 1;
    }

    /** Inserts before the method's last {@code RETURN}, so a multi-return method still hooks once. */
    private static int tailHook(ClassNode node, String name, String descriptor, InsnList code) {
        MethodNode method = find(node, name, descriptor);
        if (method == null) {
            return 0;
        }
        AbstractInsnNode last = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn.getOpcode() == RETURN) {
                last = insn;
            }
        }
        if (last == null) {
            return 0;
        }
        method.instructions.insertBefore(last, code);
        return 1;
    }

    private static MethodNode find(ClassNode node, String name, String descriptor) {
        for (MethodNode method : node.methods) {
            if (name.equals(method.name) && descriptor.equals(method.desc)) {
                return method;
            }
        }
        return null;
    }

    /** Builds {@code HookBridge.dispatch(hook, new Object[]{...})} and pops the result. */
    private static InsnList dispatch(String hook, Emit... args) {
        InsnList code = new InsnList();
        code.add(new LdcInsnNode(hook));
        code.add(new IntInsnNode(BIPUSH, args.length));
        code.add(new TypeInsnNode(ANEWARRAY, "java/lang/Object"));
        for (int i = 0; i < args.length; i++) {
            code.add(new InsnNode(DUP));
            code.add(new IntInsnNode(BIPUSH, i));
            args[i].into(code);
            code.add(new InsnNode(AASTORE));
        }
        code.add(new MethodInsnNode(INVOKESTATIC, BRIDGE, "dispatch", DISPATCH_DESC, false));
        code.add(new InsnNode(POP));
        return code;
    }

    private static Emit aload(int slot) {
        return list -> list.add(new VarInsnNode(ALOAD, slot));
    }

    /** {@code this.<field>} for a hook whose receiver is the listener. */
    private static Emit field(String owner, String name, String descriptor) {
        return list -> {
            list.add(new VarInsnNode(ALOAD, 0));
            list.add(new FieldInsnNode(GETFIELD, owner, name, descriptor));
        };
    }

    /** {@code this.clientInformation.language()} as one array element. */
    private static Emit language() {
        return list -> {
            list.add(new VarInsnNode(ALOAD, 0));
            list.add(new FieldInsnNode(GETFIELD, CONFIG_LISTENER, "clientInformation",
                    "L" + CLIENT_INFORMATION + ";"));
            list.add(new MethodInsnNode(INVOKEVIRTUAL, CLIENT_INFORMATION, "language",
                    "()Ljava/lang/String;", false));
        };
    }

    /** {@code this.<method>()} for a hook whose receiver is the listener. */
    private static Emit invoke(String owner, String name, String descriptor) {
        return list -> {
            list.add(new VarInsnNode(ALOAD, 0));
            list.add(new MethodInsnNode(INVOKEVIRTUAL, owner, name, descriptor, false));
        };
    }

    private interface Emit {
        void into(InsnList list);
    }
}
