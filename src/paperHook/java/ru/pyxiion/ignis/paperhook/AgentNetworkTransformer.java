package ru.pyxiion.ignis.paperhook;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.function.Consumer;

/**
 * Java-agent transformer for the network/listener-side PxIgnis hooks. Every site, name,
 * descriptor and local slot below was verified against the Paper 26.3 mapped server jar
 * ({@code paper/.gradle/caches/paperweight/taskCache/mappedServerJar.jar}) with
 * {@code javap} and the jar's own sources, mirroring the Fabric API mixin site in brackets:
 *
 * <ul>
 *   <li>{@code player.login} — in {@code PlayerList.placeNewPlayer} immediately after the game listener
 *       is constructed. A string response disconnects with that reason before player join.</li>
 *   <li>{@code player.respawn} — before the final {@code areturn} of
 *       {@code PlayerList.respawn(ServerPlayer, boolean, Entity$RemovalReason, PlayerRespawnEvent$RespawnReason):ServerPlayer}
 *       [Fabric {@code ServerPlayerEvents.AFTER_RESPAWN}, {@code @At("TAIL")}].
 *       Args: {@code [player, alive]} where {@code player} is the returned {@code ServerPlayer}
 *       (local slot 9, immediately reloaded for the {@code areturn}) and {@code alive} is
 *       {@code Boolean.valueOf(keepAllPlayerData)} (slot 2). The early abort return
 *       ({@code aload_1; areturn}, player disconnected mid-respawn) does not fire.
 *       Non-cancellable: the dispatch result is popped.</li>
 *   <li>{@code player.chat} — head of the Paper 4-arg
 *       {@code PlayerList.broadcastChatMessage(PlayerChatMessage, ServerPlayer, ChatType$Bound, Function)V}
 *       [Fabric {@code ServerMessageEvents.ALLOW_CHAT_MESSAGE} at the head of the vanilla
 *       3-arg overload]. Paper's 3-arg overload delegates to this 4-arg one, and the
 *       format-changed chat path calls the 4-arg one directly, so this is the single choke
 *       point reached exactly once per broadcast.
 *       Args: {@code [sender, message]} (slots 2, 1; {@code message} is the
 *       {@code PlayerChatMessage}, its text is {@code signedBody().content()} /
 *       {@code signedContent()}). {@link Boolean#FALSE} cancels: returns before anything is
 *       logged or broadcast. The {@code CommandSourceStack} overload (command-source chat)
 *       is not hooked.</li>
 *   <li>{@code player.use_item} — head of
 *       {@code ServerPlayerGameMode.useItem(ServerPlayer, Level, ItemStack, InteractionHand):InteractionResult}
 *       [Fabric {@code UseItemCallback} at the head of {@code ServerPlayerGameMode.useItem}].
 *       Args: {@code [player, level, hand]} (slots 1, 2, 4).
 *       {@link Boolean#FALSE} returns {@code InteractionResult.FAIL} without using the item.
 *       (Fabric additionally resends the menus on cancel because the client predicted the
 *       use; this transformer only returns FAIL — the handler receives the live
 *       {@code ServerPlayer} and can resync itself from the dispatch call.)</li>
 *   <li>{@code block.use} — head of
 *       {@code ServerPlayerGameMode.useItemOn(ServerPlayer, Level, ItemStack, InteractionHand, BlockHitResult):InteractionResult}
 *       [Fabric {@code UseBlockCallback} at the head of {@code ServerPlayerGameMode.useItemOn}].
 *       Args: {@code [player, level, hand, hitResult]} (slots 1, 2, 4, 5); the handler derives
 *       the position from {@code hitResult.getBlockPos()} and the block id from
 *       {@code level.getBlockState(pos)} exactly as FabricIgnis does.
 *       {@link Boolean#FALSE} returns {@code InteractionResult.FAIL}. Menu resync as for
 *       {@code player.use_item}.</li>
 *   <li>{@code player.attack} — head of {@code Player.attack(Entity)V}
 *       [Fabric {@code AttackEntityCallback} at the head of {@code Player.attack}, MAIN_HAND].
 *       Args: {@code [player, target]} ({@code this}, slot 1). {@code ServerPlayer} does not
 *       override {@code attack}, so {@code this} is the {@code ServerPlayer} on the server;
 *       the handler must still treat a non-{@code ServerPlayer} {@code this} as allow, as the
 *       Fabric mixin only fires for server players. {@link Boolean#FALSE} returns immediately,
 *       skipping the attack (and Paper's {@code PrePlayerAttackEntityEvent}).</li>
 *   <li>{@code player.interact} — immediately before the first
 *       {@code ServerPlayer.getItemInHand(InteractionHand)} invocation inside
 *       {@code ServerGamePacketListenerImpl.handleInteract(ServerboundInteractPacket)V}
 *       [Fabric {@code UseEntityCallback} injected at that same INVOKE].
 *       Args: {@code [player, target, hand]} — {@code this.player}, local slot 3
 *       ({@code Entity target}) and slot 5 ({@code InteractionHand hand}).
 *       {@link Boolean#FALSE} pops the pending receiver/argument pair and returns from
 *       {@code handleInteract}, preserving every earlier guard (same-thread check, immobile
 *       check, client-loaded check, null/out-of-bounds/out-of-range target checks) and
 *       running before Paper's {@code PlayerInteractAtEntityEvent}, exactly like Fabric.
 *       Attack packets take Paper's separate {@code handleAttack} path and are not seen here.</li>
 * </ul>
 *
 * <p>{@code player.kill} is intentionally absent: it belongs to
 * {@code AgentEntityTransformer} and is not hooked here, so the two transformers never
 * double-fire it.
 *
 * <p>Injected code calls the bootstrap-visible
 * {@code ru.pyxiion.ignis.paperhook.HookBridge.dispatch(String, Object[]): Object}
 * ({@code (Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;}); {@code null} allows,
 * {@link Boolean#FALSE} cancels where the site interprets it that way. Handler exceptions
 * propagate to the injected site, so the installed handler must not let any escape; the
 * transformer itself never throws (any failure returns {@code null}, leaving the class
 * unmodified).
 *
 * <p>Frames: like the sibling transformers this uses {@code COMPUTE_MAXS} only and never
 * loads target classes. Cancellable sites need one new branch target; each gets an explicit
 * {@code F_NEW} frame with the exact locals/stack verified at that point; original frames
 * are read expanded ({@code EXPAND_FRAMES}) so the writer recomputes their offsets after
 * the inserted bytes. All insertions are stack-neutral on the allow path.
 * Login additionally uses slot 5 (the first local after the constructor parameters) as a
 * scratch slot for the dispatch result, overwritten before the constructor returns.
 *
 * <p>Stateless and thread-safe. Non-target classes, name/byte mismatches and unparseable
 * input all return {@code null}. Requires an ASM new enough for the target class-file
 * version (Paper 26.3 is class-file 69 / Java 25, i.e. ASM 9.8+).
 */
public final class AgentNetworkTransformer implements Opcodes {

    private static final String BRIDGE_CLASS = "ru/pyxiion/ignis/paperhook/HookBridge";
    private static final String BRIDGE_DESC = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";

    private static final String GAME_MODE_CLASS = "net/minecraft/server/level/ServerPlayerGameMode";
    private static final String PLAYER_CLASS = "net/minecraft/world/entity/player/Player";
    private static final String PLAYER_LIST_CLASS = "net/minecraft/server/players/PlayerList";
    private static final String LISTENER_CLASS = "net/minecraft/server/network/ServerGamePacketListenerImpl";
    private static final String SERVER_PLAYER_CLASS = "net/minecraft/server/level/ServerPlayer";

    private static final String USE_ITEM_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;"
                    + "Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;";
    private static final String USE_ITEM_ON_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;"
                    + "Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;"
                    + "Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;";
    private static final String ATTACK_DESC = "(Lnet/minecraft/world/entity/Entity;)V";
    private static final String CHAT_DESC =
            "(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;"
                    + "Lnet/minecraft/network/chat/ChatType$Bound;Ljava/util/function/Function;)V";
    private static final String RESPAWN_DESC =
            "(Lnet/minecraft/server/level/ServerPlayer;ZLnet/minecraft/world/entity/Entity$RemovalReason;"
                    + "Lorg/bukkit/event/player/PlayerRespawnEvent$RespawnReason;)Lnet/minecraft/server/level/ServerPlayer;";
    private static final String LISTENER_INIT_DESC =
            "(Lnet/minecraft/server/MinecraftServer;Lnet/minecraft/network/Connection;"
                    + "Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)V";
    private static final String HANDLE_INTERACT_DESC =
            "(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V";
    private static final String GET_ITEM_IN_HAND_DESC =
            "(Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/item/ItemStack;";

    /** Local slot of {@code player} in {@code PlayerList.respawn} (its LocalVariableTable). */
    private static final int RESPAWN_PLAYER_SLOT = 9;
    /** {@code keepAllPlayerData} parameter slot in {@code PlayerList.respawn}. */
    private static final int RESPAWN_ALIVE_SLOT = 2;
    /** {@code target} local in {@code ServerGamePacketListenerImpl.handleInteract}. */
    private static final int INTERACT_TARGET_SLOT = 3;
    /** {@code hand} local in {@code ServerGamePacketListenerImpl.handleInteract}. */
    private static final int INTERACT_HAND_SLOT = 5;
    private static final String DEFAULT_LOGIN_REASON = "You are not allowed to join this server";

    private AgentNetworkTransformer() {
    }

    /**
     * @return transformed bytes for the four target classes, or {@code null} for anything else
     *         (including targets whose expected methods were not found, and any failure).
     */
    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        String className = internalClassName == null ? null : internalClassName.replace('.', '/');
        boolean gameMode = GAME_MODE_CLASS.equals(className);
        boolean player = PLAYER_CLASS.equals(className);
        boolean playerList = PLAYER_LIST_CLASS.equals(className);
        boolean listener = LISTENER_CLASS.equals(className);
        if (className != null && !gameMode && !player && !playerList && !listener) {
            return null;
        }
        try {
            ClassReader reader = new ClassReader(bytes);
            if (className == null) {
                gameMode = GAME_MODE_CLASS.equals(reader.getClassName());
                player = PLAYER_CLASS.equals(reader.getClassName());
                playerList = PLAYER_LIST_CLASS.equals(reader.getClassName());
                listener = LISTENER_CLASS.equals(reader.getClassName());
                if (!gameMode && !player && !playerList && !listener) {
                    return null;
                }
            } else if (!className.equals(reader.getClassName())) {
                return null;
            }
            int[] injected = {0};
            boolean isGameMode = gameMode;
            boolean isPlayer = player;
            boolean isPlayerList = playerList;
            boolean isListener = listener;
            // The login hook adds a branch inside PlayerList; compute its frames from server class resources.
            ClassWriter writer = isPlayerList
                    ? new HookClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS)
                    : new ClassWriter(ClassWriter.COMPUTE_MAXS);
            ClassVisitor visitor = new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor,
                                                 String signature, String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (mv == null) {
                        return null;
                    }
                    if (isGameMode) {
                        if ("useItem".equals(name) && USE_ITEM_DESC.equals(descriptor)) {
                            return headHook(mv, "player.use_item", injected,
                                    new Object[]{GAME_MODE_CLASS, SERVER_PLAYER_CLASS,
                                            "net/minecraft/world/level/Level",
                                            "net/minecraft/world/item/ItemStack",
                                            "net/minecraft/world/InteractionHand"},
                                    true, aload(1), aload(2), aload(4));
                        }
                        if ("useItemOn".equals(name) && USE_ITEM_ON_DESC.equals(descriptor)) {
                            return headHook(mv, "block.use", injected,
                                    new Object[]{GAME_MODE_CLASS, SERVER_PLAYER_CLASS,
                                            "net/minecraft/world/level/Level",
                                            "net/minecraft/world/item/ItemStack",
                                            "net/minecraft/world/InteractionHand",
                                            "net/minecraft/world/phys/BlockHitResult"},
                                    true, aload(1), aload(2), aload(4), aload(5));
                        }
                        return mv;
                    }
                    if (isPlayer) {
                        if (!"attack".equals(name) || !ATTACK_DESC.equals(descriptor)) {
                            return mv;
                        }
                        return headHook(mv, "player.attack", injected,
                                new Object[]{PLAYER_CLASS, "net/minecraft/world/entity/Entity"},
                                false, aload(0), aload(1));
                    }
                    if (isPlayerList) {
                        if ("broadcastChatMessage".equals(name) && CHAT_DESC.equals(descriptor)) {
                            return headHook(mv, "player.chat", injected,
                                    new Object[]{PLAYER_LIST_CLASS,
                                            "net/minecraft/network/chat/PlayerChatMessage",
                                            SERVER_PLAYER_CLASS,
                                            "net/minecraft/network/chat/ChatType$Bound",
                                            "java/util/function/Function"},
                                    false, aload(2), aload(1));
                        }
                        if ("placeNewPlayer".equals(name) &&
                                "(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)V".equals(descriptor)) {
                            return new MethodVisitor(Opcodes.ASM9, mv) {
                                private boolean listenerCreated;
                                private boolean done;
                                @Override public void visitMethodInsn(int opcode, String owner, String method,
                                        String desc, boolean isInterface) {
                                    super.visitMethodInsn(opcode, owner, method, desc, isInterface);
                                    if (opcode == INVOKESPECIAL && LISTENER_CLASS.equals(owner) &&
                                            "<init>".equals(method) && LISTENER_INIT_DESC.equals(desc)) listenerCreated = true;
                                }
                                @Override public void visitVarInsn(int opcode, int var) {
                                    super.visitVarInsn(opcode, var);
                                    if (!done && listenerCreated && opcode == ASTORE) {
                                        done = true;
                                        emitLoginHook(this, var, 2, 28);
                                        injected[0]++;
                                    }
                                }
                            };
                        }
                        if (!"respawn".equals(name) || !RESPAWN_DESC.equals(descriptor)) {
                            return mv;
                        }
                        return new MethodVisitor(Opcodes.ASM9, mv) {
                            private int lastAload = -1;

                            @Override
                            public void visitVarInsn(int opcode, int var) {
                                if (opcode == ALOAD) {
                                    lastAload = var;
                                }
                                super.visitVarInsn(opcode, var);
                            }

                            @Override
                            public void visitInsn(int opcode) {
                                if (opcode == ARETURN && lastAload == RESPAWN_PLAYER_SLOT) {
                                    // Stack holds the return value; the snippet is balanced above it.
                                    emitDispatch(this, "player.respawn", true,
                                            aload(RESPAWN_PLAYER_SLOT), boxedBoolean(RESPAWN_ALIVE_SLOT));
                                    injected[0]++;
                                }
                                super.visitInsn(opcode);
                            }
                        };
                    }
                    if (isListener) {
                        if (!"handleInteract".equals(name) || !HANDLE_INTERACT_DESC.equals(descriptor)) {
                            return mv;
                        }
                        return new MethodVisitor(Opcodes.ASM9, mv) {
                            private boolean fired;

                            @Override
                            public void visitMethodInsn(int opcode, String owner, String methodName,
                                                        String methodDescriptor, boolean isInterface) {
                                if (!fired && opcode == INVOKEVIRTUAL
                                        && SERVER_PLAYER_CLASS.equals(owner)
                                        && "getItemInHand".equals(methodName)
                                        && GET_ITEM_IN_HAND_DESC.equals(methodDescriptor)) {
                                    // Stack holds [player, hand] for the pending invocation;
                                    // the snippet is balanced above it, and the cancel path
                                    // pops the pair before returning.
                                    emitDispatch(this, "player.interact", false,
                                            listenerPlayer(), aload(INTERACT_TARGET_SLOT),
                                            aload(INTERACT_HAND_SLOT));
                                    this.visitFieldInsn(GETSTATIC, "java/lang/Boolean", "FALSE",
                                            "Ljava/lang/Boolean;");
                                    Label allow = new Label();
                                    this.visitJumpInsn(IF_ACMPNE, allow);
                                    this.visitInsn(POP);
                                    this.visitInsn(POP);
                                    this.visitInsn(RETURN);
                                    emitFrame(this,
                                            new Object[]{LISTENER_CLASS,
                                                    "net/minecraft/network/protocol/game/ServerboundInteractPacket",
                                                    "net/minecraft/server/level/ServerLevel",
                                                    "net/minecraft/world/entity/Entity",
                                                    "net/minecraft/world/phys/AABB",
                                                    "net/minecraft/world/InteractionHand",
                                                    "net/minecraft/world/phys/Vec3"},
                                            new Object[]{SERVER_PLAYER_CLASS,
                                                    "net/minecraft/world/InteractionHand"});
                                    this.visitLabel(allow);
                                    fired = true;
                                    injected[0]++;
                                }
                                super.visitMethodInsn(opcode, owner, methodName, methodDescriptor, isInterface);
                            }
                        };
                    }
                    return mv;
                }
            };
            // EXPAND_FRAMES: head insertions shift every later frame; full frames on
            // read let the writer recompute their offsets at the new label positions.
            reader.accept(visitor, ClassReader.EXPAND_FRAMES);
            int expected = isGameMode ? 2 : isPlayer ? 1 : isPlayerList ? 3 : 1;
            if (injected[0] != expected) throw new IllegalStateException(
                    "Expected " + expected + " network hooks in " + className + ", found " + injected[0]);
            return writer.toByteArray();
        } catch (RuntimeException e) {
            throw e;
        }
    }

    /**
     * Method-head cancellable hook: dispatch, and on {@link Boolean#FALSE} return immediately
     * ({@code RETURN} for void methods, {@code InteractionResult.FAIL} otherwise).
     */
    private static MethodVisitor headHook(MethodVisitor mv, String hook, int[] injected,
                                          Object[] frameLocals, boolean failResult,
                                          Consumer<MethodVisitor>... args) {
        return new MethodVisitor(Opcodes.ASM9, mv) {
            @Override
            public void visitCode() {
                super.visitCode();
                emitDispatch(this, hook, false, args);
                this.visitFieldInsn(GETSTATIC, "java/lang/Boolean", "FALSE", "Ljava/lang/Boolean;");
                Label allow = new Label();
                this.visitJumpInsn(IF_ACMPNE, allow);
                if (failResult) {
                    this.visitFieldInsn(GETSTATIC, "net/minecraft/world/InteractionResult", "FAIL",
                            "Lnet/minecraft/world/InteractionResult$Fail;");
                    this.visitInsn(ARETURN);
                } else {
                    this.visitInsn(RETURN);
                }
                emitFrame(this, frameLocals, new Object[0]);
                this.visitLabel(allow);
                injected[0]++;
            }
        };
    }

    private static void emitLoginHook(MethodVisitor mv, int listenerSlot, int playerSlot, int scratchSlot) {
        emitDispatch(mv, "player.login", false, aload(playerSlot));
        mv.visitVarInsn(ASTORE, scratchSlot);
        Label stringReason = new Label();
        Label allow = new Label();
        mv.visitVarInsn(ALOAD, scratchSlot);
        mv.visitTypeInsn(INSTANCEOF, "java/lang/String");
        mv.visitJumpInsn(IFNE, stringReason);
        mv.visitVarInsn(ALOAD, scratchSlot);
        mv.visitFieldInsn(GETSTATIC, "java/lang/Boolean", "FALSE", "Ljava/lang/Boolean;");
        mv.visitJumpInsn(IF_ACMPNE, allow);
        emitDisconnect(mv, listenerSlot, mv2 -> mv2.visitLdcInsn(DEFAULT_LOGIN_REASON));
        mv.visitInsn(RETURN);
        mv.visitLabel(stringReason);
        emitDisconnect(mv, listenerSlot, mv2 -> {
            mv2.visitVarInsn(ALOAD, scratchSlot);
            mv2.visitTypeInsn(CHECKCAST, "java/lang/String");
        });
        mv.visitInsn(RETURN);
        mv.visitLabel(allow);
    }

    private static void emitDisconnect(MethodVisitor mv, int listenerSlot, Consumer<MethodVisitor> reason) {
        mv.visitVarInsn(ALOAD, listenerSlot);
        reason.accept(mv);
        mv.visitMethodInsn(INVOKESTATIC, "net/minecraft/network/chat/Component", "literal",
                "(Ljava/lang/String;)Lnet/minecraft/network/chat/MutableComponent;", true);
        mv.visitMethodInsn(INVOKEVIRTUAL, LISTENER_CLASS, "disconnect",
                "(Lnet/minecraft/network/chat/Component;)V", false);
    }

    private static void emitFrame(MethodVisitor mv, Object[] locals, Object[] stack) {
        mv.visitFrame(Opcodes.F_NEW, locals.length, locals, stack.length, stack);
    }

    private static Consumer<MethodVisitor> aload(int slot) {
        return mv -> mv.visitVarInsn(ALOAD, slot);
    }

    private static Consumer<MethodVisitor> boxedBoolean(int slot) {
        return mv -> {
            mv.visitVarInsn(ILOAD, slot);
            mv.visitMethodInsn(INVOKESTATIC, "java/lang/Boolean", "valueOf",
                    "(Z)Ljava/lang/Boolean;", false);
        };
    }

    /** Emits {@code this.player} for a {@code ServerGamePacketListenerImpl} receiver. */
    private static Consumer<MethodVisitor> listenerPlayer() {
        return mv -> {
            mv.visitVarInsn(ALOAD, 0);
            mv.visitFieldInsn(GETFIELD, LISTENER_CLASS, "player",
                    "Lnet/minecraft/server/level/ServerPlayer;");
        };
    }

    /**
     * Emits {@code HookBridge.dispatch(hook, new Object[]{args...})}. When {@code pop} is set
     * the result is popped here; otherwise it is left on the stack for the caller to test.
     */
    @SafeVarargs
    private static void emitDispatch(MethodVisitor mv, String hook, boolean pop,
                                     Consumer<MethodVisitor>... args) {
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
        if (pop) {
            mv.visitInsn(POP);
        }
    }
}
