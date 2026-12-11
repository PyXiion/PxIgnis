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
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Paper (26.3, Mojang mappings) bytecode hooks for the inventory/item events that Fabric reaches through
 * mixins. Every hook is an injected call to {@code HookBridge.dispatch(String, Object[])}: a {@code null}
 * (or any non-{@code Boolean.FALSE}) result lets the vanilla code run, {@code Boolean.FALSE} cancels it.
 * NMS types appear only as internal-name strings in the emitted bytecode, never as compile-time references,
 * so this class compiles against ASM alone.
 *
 * <p>Hook names and argument arrays (objects are the live NMS objects, ints are boxed):
 * <ul>
 *   <li>{@code player.swap_hands} — [ServerPlayer, ItemStack main copy, ItemStack off copy]</li>
 *   <li>{@code player.held_slot} — [ServerPlayer, Integer from, Integer to]</li>
 *   <li>{@code player.drop} — [ServerPlayer, ItemStack, Integer count]; fired for hotbar drop and for
 *       container throw / outside-click drop, never for both paths of one packet</li>
 *   <li>{@code player.consume} — [ServerPlayer (the LivingEntity), ItemStack in use]</li>
 *   <li>{@code player.pickup} — [ServerPlayer, ItemStack entity stack]</li>
 *   <li>{@code player.container_click} — [AbstractContainerMenu, Player, Integer slot, Integer button,
 *       ContainerInput action]</li>
 *   <li>{@code container.close} — [AbstractContainerMenu, Player]; notification only, result ignored</li>
 * </ul>
 */
public final class AgentInteractionTransformer {

    private static final String HOOK_BRIDGE = "ru/pyxiion/ignis/paperhook/HookBridge";
    private static final String DISPATCH_DESC = "(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;";

    private static final String SGPL = "net/minecraft/server/network/ServerGamePacketListenerImpl";
    private static final String SERVER_PLAYER = "net/minecraft/server/level/ServerPlayer";
    private static final String PLAYER = "net/minecraft/world/entity/player/Player";
    private static final String INVENTORY = "net/minecraft/world/entity/player/Inventory";
    private static final String LIVING = "net/minecraft/world/entity/LivingEntity";
    private static final String ITEM_ENTITY = "net/minecraft/world/entity/item/ItemEntity";
    private static final String ITEM_STACK = "net/minecraft/world/item/ItemStack";
    private static final String ACM = "net/minecraft/world/inventory/AbstractContainerMenu";
    private static final String SLOT = "net/minecraft/world/inventory/Slot";
    private static final String NONNULL_LIST = "net/minecraft/core/NonNullList";
    private static final String PACKET_ACTION = "net/minecraft/network/protocol/game/ServerboundPlayerActionPacket";
    private static final String ACTION = PACKET_ACTION + "$Action";
    private static final String PACKET_CARRIED = "net/minecraft/network/protocol/game/ServerboundSetCarriedItemPacket";
    private static final String PACKET_CLICK = "net/minecraft/network/protocol/game/ServerboundContainerClickPacket";
    private static final String CONTAINER_INPUT = "net/minecraft/world/inventory/ContainerInput";
    private static final String HELD_SLOT_PACKET = "net/minecraft/network/protocol/game/ClientboundSetHeldSlotPacket";
    private static final String PACKET = "net/minecraft/network/protocol/Packet";
    private static final String PACKET_UTILS = "net/minecraft/network/protocol/PacketUtils";

    private AgentInteractionTransformer() {
    }

    @FunctionalInterface
    private interface Emit {
        void emit(InsnList l);
    }

    /** Agent entry point: returns transformed bytes for a targeted class, {@code null} for anything else. */
    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (internalClassName == null || bytes == null) {
            return null;
        }
        boolean target = internalClassName.equals(SGPL)
            || internalClassName.equals(LIVING)
            || internalClassName.equals(ITEM_ENTITY)
            || internalClassName.equals(ACM);
        if (!target) {
            return null;
        }
        try {
            return transformClass(bytes);
        } catch (RuntimeException e) {
            throw e;
        }
    }

    private static byte[] transformClass(byte[] bytes) {
        ClassReader reader = new ClassReader(bytes);
        ClassNode cn = new ClassNode();
        reader.accept(cn, ClassReader.EXPAND_FRAMES);
        if (alreadyPatched(cn)) {
            return null;
        }
        boolean patched = false;
        switch (cn.name) {
            case SGPL -> {
                patched |= require(patchSwapHands(findMethod(cn, "handlePlayerAction", "(L" + PACKET_ACTION + ";)V")), "patchSwapHands in " + cn.name);
                patched |= require(patchHotbarDrop(findMethod(cn, "handlePlayerAction", "(L" + PACKET_ACTION + ";)V")), "patchHotbarDrop in " + cn.name);
                patched |= require(patchHeldSlot(findMethod(cn, "handleSetCarriedItem", "(L" + PACKET_CARRIED + ";)V")), "patchHeldSlot in " + cn.name);
                patched |= require(patchContainerDrop(findMethod(cn, "handleContainerClick", "(L" + PACKET_CLICK + ";)V")), "patchContainerDrop in " + cn.name);
            }
            case LIVING -> patched |= require(patchConsume(findMethod(cn, "completeUsingItem", "()V")), "patchConsume in " + cn.name);
            case ITEM_ENTITY -> patched |= require(patchPickup(findMethod(cn, "playerTouch", "(L" + PLAYER + ";)V")), "patchPickup in " + cn.name);
            case ACM -> {
                patched |= require(patchClicked(findMethod(cn, "clicked",
                    "(IIL" + CONTAINER_INPUT + ";L" + PLAYER + ";)V")), "patchClicked in " + cn.name);
                patched |= require(patchRemoved(findMethod(cn, "removed", "(L" + PLAYER + ";)V")), "patchRemoved in " + cn.name);
            }
            default -> {
            }
        }
        if (!patched) {
            return null;
        }
        ClassWriter cw = new HookClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cn.accept(cw);
        return cw.toByteArray();
    }

    private static boolean require(boolean matched, String hook) {
        if (!matched) throw new IllegalStateException("Missing " + hook);
        return true;
    }

    private static boolean alreadyPatched(ClassNode cn) {
        for (MethodNode m : cn.methods) {
            for (AbstractInsnNode insn : m.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(HOOK_BRIDGE)) {
                    return true;
                }
            }
        }
        return false;
    }

    // --------------------------------------------------------------------------------------------------------
    // Sites. Each returns false (no injection) when its anchor is not found in the mapped jar layout.

    /** player.swap_hands: after ServerPlayer.resetLastActionTime() in handlePlayerAction (Fabric site). */
    private static boolean patchSwapHands(MethodNode m) {
        AbstractInsnNode anchor = m == null ? null
            : findInvoke(m, SERVER_PLAYER, "resetLastActionTime", "()V", 0);
        if (anchor == null) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode cancel = new LabelNode();
        InsnList s = new InsnList();
        emitPacketAction(s);
        s.add(new FieldInsnNode(Opcodes.GETSTATIC, ACTION, "SWAP_ITEM_WITH_OFFHAND", "L" + ACTION + ";"));
        jump(s, Opcodes.IF_ACMPNE, allow);
        emitPlayer(s);
        call(s, Opcodes.INVOKEVIRTUAL, SERVER_PLAYER, "isSpectator", "()Z");
        jump(s, Opcodes.IFNE, allow);
        dispatch(s, "player.swap_hands",
            AgentInteractionTransformer::emitPlayer,
            l -> { emitMainHand(l); call(l, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "copy", "()L" + ITEM_STACK + ";"); },
            l -> { emitOffhand(l); call(l, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "copy", "()L" + ITEM_STACK + ";"); });
        cancelJump(s, cancel);
        gotoLabel(s, allow);
        s.add(cancel);
        s.add(new InsnNode(Opcodes.RETURN));
        s.add(allow);
        m.instructions.insert(anchor, s);
        return true;
    }

    /** player.held_slot: after PacketUtils.ensureRunningOnSameThread in handleSetCarriedItem (Fabric site). */
    private static boolean patchHeldSlot(MethodNode m) {
        AbstractInsnNode anchor = m == null ? null
            : findInvoke(m, PACKET_UTILS, "ensureRunningOnSameThread", null, 0);
        if (anchor == null) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode cancel = new LabelNode();
        InsnList s = new InsnList();
        emitTo(s);
        constant(s, 0);
        jump(s, Opcodes.IF_ICMPLT, allow);
        emitTo(s);
        call(s, Opcodes.INVOKESTATIC, INVENTORY, "getSelectionSize", "()I");
        jump(s, Opcodes.IF_ICMPGE, allow);
        emitTo(s);
        emitFrom(s);
        jump(s, Opcodes.IF_ICMPEQ, allow);
        dispatch(s, "player.held_slot",
            AgentInteractionTransformer::emitPlayer,
            l -> boxed(l, AgentInteractionTransformer::emitFrom),
            l -> boxed(l, AgentInteractionTransformer::emitTo));
        cancelJump(s, cancel);
        gotoLabel(s, allow);
        s.add(cancel);
        // Resync like Fabric: put the unchanged held slot back on the client, then skip the change.
        s.add(new VarInsnNode(Opcodes.ALOAD, 0));
        s.add(new TypeInsnNode(Opcodes.NEW, HELD_SLOT_PACKET));
        s.add(new InsnNode(Opcodes.DUP));
        emitFrom(s);
        call(s, Opcodes.INVOKESPECIAL, HELD_SLOT_PACKET, "<init>", "(I)V");
        call(s, Opcodes.INVOKEVIRTUAL, SGPL, "send", "(L" + PACKET + ";)V");
        s.add(new InsnNode(Opcodes.RETURN));
        s.add(allow);
        m.instructions.insert(anchor, s);
        return true;
    }

    /**
     * player.drop for hotbar Q: Fabric injects at the head of handlePlayerAction. Here the head runs before
     * PacketUtils.ensureRunningOnSameThread, so the hook sits after that call and the immobile /
     * client-loaded guards instead, at the empty-stack point before getPos is read.
     */
    private static boolean patchHotbarDrop(MethodNode m) {
        AbstractInsnNode anchor = m == null ? null : firstLoadBefore(m, findInvoke(m, PACKET_ACTION, "getPos", null, 0));
        if (anchor == null) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode itemBlock = new LabelNode();
        LabelNode allCancel = new LabelNode();
        LabelNode itemCancel = new LabelNode();
        InsnList s = new InsnList();
        emitPacketAction(s);
        s.add(new FieldInsnNode(Opcodes.GETSTATIC, ACTION, "DROP_ITEM", "L" + ACTION + ";"));
        jump(s, Opcodes.IF_ACMPEQ, itemBlock);
        emitPacketAction(s);
        s.add(new FieldInsnNode(Opcodes.GETSTATIC, ACTION, "DROP_ALL_ITEMS", "L" + ACTION + ";"));
        jump(s, Opcodes.IF_ACMPNE, allow);
        mainHandEmptyGuard(s, allow);
        // DROP_ALL_ITEMS block (fallthrough): count is the whole stack.
        dispatch(s, "player.drop",
            AgentInteractionTransformer::emitPlayer,
            AgentInteractionTransformer::emitMainHand,
            l -> boxed(l, x -> { emitMainHand(x); call(x, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "getCount", "()I"); }));
        cancelJump(s, allCancel);
        gotoLabel(s, allow);
        s.add(allCancel);
        menuResyncAndReturn(s);
        s.add(itemBlock);
        mainHandEmptyGuard(s, allow);
        dispatch(s, "player.drop",
            AgentInteractionTransformer::emitPlayer,
            AgentInteractionTransformer::emitMainHand,
            l -> boxed(l, x -> constant(x, 1)));
        cancelJump(s, itemCancel);
        gotoLabel(s, allow);
        s.add(itemCancel);
        menuResyncAndReturn(s);
        s.add(allow);
        m.instructions.insertBefore(anchor, s);
        return true;
    }

    /**
     * player.drop for container throw / outside click: Fabric injects before the
     * AbstractContainerMenu.getStateId() invoke in handleContainerClick. In Paper that invoke sits in the
     * state-id comparison right after the slot index is stored in local 3, so the hook goes at that
     * empty-stack point, before the comparison. Locals: 1 = packet, 3 = slotNum.
     */
    private static boolean patchContainerDrop(MethodNode m) {
        AbstractInsnNode anchor = m == null ? null : firstLoadBefore(m, findInvoke(m, PACKET_CLICK, "stateId", null, 0));
        if (anchor == null) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode throwCheck = new LabelNode();
        LabelNode carriedGuard = new LabelNode();
        LabelNode throwAll = new LabelNode();
        LabelNode throwOne = new LabelNode();
        LabelNode carriedAll = new LabelNode();
        LabelNode carriedOne = new LabelNode();
        LabelNode cThrowAll = new LabelNode();
        LabelNode cThrowOne = new LabelNode();
        LabelNode cCarriedAll = new LabelNode();
        LabelNode cCarriedOne = new LabelNode();
        InsnList s = new InsnList();
        // THROW -> throwCheck; PICKUP with slot -999 -> carriedGuard; anything else -> allow.
        emitPacketInput(s);
        s.add(new FieldInsnNode(Opcodes.GETSTATIC, CONTAINER_INPUT, "THROW", "L" + CONTAINER_INPUT + ";"));
        jump(s, Opcodes.IF_ACMPEQ, throwCheck);
        emitPacketInput(s);
        s.add(new FieldInsnNode(Opcodes.GETSTATIC, CONTAINER_INPUT, "PICKUP", "L" + CONTAINER_INPUT + ";"));
        jump(s, Opcodes.IF_ACMPNE, allow);
        emitPacketSlot(s);
        constant(s, -999);
        jump(s, Opcodes.IF_ICMPNE, allow);
        gotoLabel(s, carriedGuard);
        // Fabric THROW handling: slot -1 drops the carried stack; other out-of-range or empty slots raise nothing.
        s.add(throwCheck);
        s.add(new VarInsnNode(Opcodes.ILOAD, 3));
        constant(s, -1);
        jump(s, Opcodes.IF_ICMPEQ, carriedGuard);
        s.add(new VarInsnNode(Opcodes.ILOAD, 3));
        constant(s, 0);
        jump(s, Opcodes.IF_ICMPLT, allow);
        s.add(new VarInsnNode(Opcodes.ILOAD, 3));
        emitMenu(s);
        s.add(new FieldInsnNode(Opcodes.GETFIELD, ACM, "slots", "L" + NONNULL_LIST + ";"));
        call(s, Opcodes.INVOKEVIRTUAL, NONNULL_LIST, "size", "()I");
        jump(s, Opcodes.IF_ICMPGE, allow);
        emitSlotItem(s);
        call(s, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "isEmpty", "()Z");
        jump(s, Opcodes.IFNE, allow);
        emitPacketButton(s);
        constant(s, 1);
        jump(s, Opcodes.IF_ICMPEQ, throwAll);
        gotoLabel(s, throwOne);
        s.add(carriedGuard);
        emitCarried(s);
        call(s, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "isEmpty", "()Z");
        jump(s, Opcodes.IFNE, allow);
        emitPacketButton(s);
        constant(s, 1);
        jump(s, Opcodes.IF_ICMPEQ, carriedAll);
        gotoLabel(s, carriedOne);
        // Four straight-line dispatch blocks (mode x button); each cancelled block resyncs the menu and returns.
        s.add(throwAll);
        dispatch(s, "player.drop",
            AgentInteractionTransformer::emitPlayer,
            AgentInteractionTransformer::emitSlotItem,
            l -> boxed(l, x -> { emitSlotItem(x); call(x, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "getCount", "()I"); }));
        cancelJump(s, cThrowAll);
        gotoLabel(s, allow);
        s.add(cThrowAll);
        menuResyncAndReturn(s);
        s.add(throwOne);
        dispatch(s, "player.drop",
            AgentInteractionTransformer::emitPlayer,
            AgentInteractionTransformer::emitSlotItem,
            l -> boxed(l, x -> constant(x, 1)));
        cancelJump(s, cThrowOne);
        gotoLabel(s, allow);
        s.add(cThrowOne);
        menuResyncAndReturn(s);
        s.add(carriedAll);
        dispatch(s, "player.drop",
            AgentInteractionTransformer::emitPlayer,
            AgentInteractionTransformer::emitCarried,
            l -> boxed(l, x -> { emitCarried(x); call(x, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "getCount", "()I"); }));
        cancelJump(s, cCarriedAll);
        gotoLabel(s, allow);
        s.add(cCarriedAll);
        menuResyncAndReturn(s);
        s.add(carriedOne);
        dispatch(s, "player.drop",
            AgentInteractionTransformer::emitPlayer,
            AgentInteractionTransformer::emitCarried,
            l -> boxed(l, x -> constant(x, 1)));
        cancelJump(s, cCarriedOne);
        gotoLabel(s, allow);
        s.add(cCarriedOne);
        menuResyncAndReturn(s);
        s.add(allow);
        m.instructions.insertBefore(anchor, s);
        return true;
    }

    /** player.consume: before the first getUsedItemHand() in completeUsingItem (Fabric site). Stack: [this]. */
    private static boolean patchConsume(MethodNode m) {
        AbstractInsnNode anchor = m == null ? null : findInvoke(m, LIVING, "getUsedItemHand", null, 0);
        if (anchor == null) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode cancel = new LabelNode();
        InsnList s = new InsnList();
        s.add(new VarInsnNode(Opcodes.ALOAD, 0));
        s.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        jump(s, Opcodes.IFEQ, allow);
        emitUseItem(s);
        call(s, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "isEmpty", "()Z");
        jump(s, Opcodes.IFNE, allow);
        dispatch(s, "player.consume",
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 0)),
            AgentInteractionTransformer::emitUseItem);
        cancelJump(s, cancel);
        gotoLabel(s, allow);
        s.add(cancel);
        // Stack still holds [this] for the invoke below us: drop it, stop the use, resend both menus, return.
        s.add(new InsnNode(Opcodes.POP));
        s.add(new VarInsnNode(Opcodes.ALOAD, 0));
        call(s, Opcodes.INVOKEVIRTUAL, LIVING, "stopUsingItem", "()V");
        s.add(new VarInsnNode(Opcodes.ALOAD, 0));
        s.add(new TypeInsnNode(Opcodes.CHECKCAST, SERVER_PLAYER));
        s.add(new FieldInsnNode(Opcodes.GETFIELD, PLAYER, "inventoryMenu",
            "Lnet/minecraft/world/inventory/InventoryMenu;"));
        call(s, Opcodes.INVOKEVIRTUAL, ACM, "sendAllDataToRemote", "()V");
        s.add(new VarInsnNode(Opcodes.ALOAD, 0));
        s.add(new TypeInsnNode(Opcodes.CHECKCAST, SERVER_PLAYER));
        s.add(new FieldInsnNode(Opcodes.GETFIELD, SERVER_PLAYER, "containerMenu", "L" + ACM + ";"));
        call(s, Opcodes.INVOKEVIRTUAL, ACM, "sendAllDataToRemote", "()V");
        s.add(new InsnNode(Opcodes.RETURN));
        s.add(allow);
        m.instructions.insertBefore(anchor, s);
        return true;
    }

    /** player.pickup: before Inventory.add in playerTouch (Fabric site). Stack: [inventory, stack]. */
    private static boolean patchPickup(MethodNode m) {
        AbstractInsnNode anchor = m == null ? null
            : findInvoke(m, INVENTORY, "add", "(L" + ITEM_STACK + ";)Z", 0);
        if (anchor == null) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode cancel = new LabelNode();
        InsnList s = new InsnList();
        s.add(new VarInsnNode(Opcodes.ALOAD, 1));
        s.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        jump(s, Opcodes.IFEQ, allow);
        dispatch(s, "player.pickup",
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 1)),
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 2)));
        cancelJump(s, cancel);
        gotoLabel(s, allow);
        s.add(cancel);
        s.add(new InsnNode(Opcodes.POP));
        s.add(new InsnNode(Opcodes.POP));
        s.add(new InsnNode(Opcodes.RETURN));
        s.add(allow);
        m.instructions.insertBefore(anchor, s);
        return true;
    }

    /** player.container_click: head of AbstractContainerMenu.clicked (Fabric ScreenHandlerMixin site). */
    private static boolean patchClicked(MethodNode m) {
        if (m == null || m.instructions.size() == 0) {
            return false;
        }
        LabelNode allow = new LabelNode();
        LabelNode cancel = new LabelNode();
        InsnList s = new InsnList();
        s.add(new VarInsnNode(Opcodes.ALOAD, 4));
        s.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        jump(s, Opcodes.IFEQ, allow);
        dispatch(s, "player.container_click",
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 0)),
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 4)),
            l -> boxed(l, x -> x.add(new VarInsnNode(Opcodes.ILOAD, 1))),
            l -> boxed(l, x -> x.add(new VarInsnNode(Opcodes.ILOAD, 2))),
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 3)));
        cancelJump(s, cancel);
        gotoLabel(s, allow);
        s.add(cancel);
        // Fabric's ContainerManager resends the whole menu when a click is refused.
        s.add(new VarInsnNode(Opcodes.ALOAD, 0));
        call(s, Opcodes.INVOKEVIRTUAL, ACM, "sendAllDataToRemote", "()V");
        s.add(new InsnNode(Opcodes.RETURN));
        s.add(allow);
        m.instructions.insertBefore(m.instructions.getFirst(), s);
        return true;
    }

    /** Container close: head of AbstractContainerMenu.removed. Notification only; the result is ignored. */
    private static boolean patchRemoved(MethodNode m) {
        if (m == null || m.instructions.size() == 0) {
            return false;
        }
        LabelNode skip = new LabelNode();
        InsnList s = new InsnList();
        s.add(new VarInsnNode(Opcodes.ALOAD, 1));
        s.add(new TypeInsnNode(Opcodes.INSTANCEOF, SERVER_PLAYER));
        jump(s, Opcodes.IFEQ, skip);
        dispatch(s, "container.close",
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 0)),
            l -> l.add(new VarInsnNode(Opcodes.ALOAD, 1)));
        s.add(new InsnNode(Opcodes.POP));
        s.add(skip);
        m.instructions.insertBefore(m.instructions.getFirst(), s);
        return true;
    }

    // --------------------------------------------------------------------------------------------------------
    // Value emitters (ServerGamePacketListenerImpl context unless noted).

    private static void emitPlayer(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 0));
        l.add(new FieldInsnNode(Opcodes.GETFIELD, SGPL, "player", "L" + SERVER_PLAYER + ";"));
    }

    private static void emitMainHand(InsnList l) {
        emitPlayer(l);
        call(l, Opcodes.INVOKEVIRTUAL, LIVING, "getMainHandItem", "()L" + ITEM_STACK + ";");
    }

    private static void emitOffhand(InsnList l) {
        emitPlayer(l);
        call(l, Opcodes.INVOKEVIRTUAL, LIVING, "getOffhandItem", "()L" + ITEM_STACK + ";");
    }

    private static void emitMenu(InsnList l) {
        emitPlayer(l);
        l.add(new FieldInsnNode(Opcodes.GETFIELD, SERVER_PLAYER, "containerMenu", "L" + ACM + ";"));
    }

    private static void emitSlotItem(InsnList l) {
        emitMenu(l);
        l.add(new VarInsnNode(Opcodes.ILOAD, 3));
        call(l, Opcodes.INVOKEVIRTUAL, ACM, "getSlot", "(I)L" + SLOT + ";");
        call(l, Opcodes.INVOKEVIRTUAL, SLOT, "getItem", "()L" + ITEM_STACK + ";");
    }

    private static void emitCarried(InsnList l) {
        emitMenu(l);
        call(l, Opcodes.INVOKEVIRTUAL, ACM, "getCarried", "()L" + ITEM_STACK + ";");
    }

    private static void emitFrom(InsnList l) {
        emitPlayer(l);
        call(l, Opcodes.INVOKEVIRTUAL, SERVER_PLAYER, "getInventory", "()L" + INVENTORY + ";");
        call(l, Opcodes.INVOKEVIRTUAL, INVENTORY, "getSelectedSlot", "()I");
    }

    private static void emitTo(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 1));
        call(l, Opcodes.INVOKEVIRTUAL, PACKET_CARRIED, "getSlot", "()I");
    }

    private static void emitPacketAction(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 1));
        call(l, Opcodes.INVOKEVIRTUAL, PACKET_ACTION, "getAction", "()L" + ACTION + ";");
    }

    private static void emitPacketInput(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 1));
        call(l, Opcodes.INVOKEVIRTUAL, PACKET_CLICK, "containerInput", "()L" + CONTAINER_INPUT + ";");
    }

    private static void emitPacketSlot(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 1));
        call(l, Opcodes.INVOKEVIRTUAL, PACKET_CLICK, "slotNum", "()S");
    }

    private static void emitPacketButton(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 1));
        call(l, Opcodes.INVOKEVIRTUAL, PACKET_CLICK, "buttonNum", "()B");
    }

    private static void emitUseItem(InsnList l) {
        l.add(new VarInsnNode(Opcodes.ALOAD, 0));
        call(l, Opcodes.INVOKEVIRTUAL, LIVING, "getUseItem", "()L" + ITEM_STACK + ";");
    }

    // --------------------------------------------------------------------------------------------------------
    // Small instruction helpers.

    private static void mainHandEmptyGuard(InsnList l, LabelNode allow) {
        emitMainHand(l);
        call(l, Opcodes.INVOKEVIRTUAL, ITEM_STACK, "isEmpty", "()Z");
        jump(l, Opcodes.IFNE, allow);
    }

    /** Fabric resends one slot/cursor packet on a cancelled drop; Paper gets the full menu resync instead. */
    private static void menuResyncAndReturn(InsnList l) {
        emitMenu(l);
        call(l, Opcodes.INVOKEVIRTUAL, ACM, "sendAllDataToRemote", "()V");
        l.add(new InsnNode(Opcodes.RETURN));
    }

    private static void dispatch(InsnList l, String hook, Emit... args) {
        l.add(new LdcInsnNode(hook));
        constant(l, args.length);
        l.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
        for (int i = 0; i < args.length; i++) {
            l.add(new InsnNode(Opcodes.DUP));
            constant(l, i);
            args[i].emit(l);
            l.add(new InsnNode(Opcodes.AASTORE));
        }
        l.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK_BRIDGE, "dispatch", DISPATCH_DESC, false));
    }

    private static void boxed(InsnList l, Emit intValue) {
        intValue.emit(l);
        call(l, Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;");
    }

    private static void cancelJump(InsnList l, LabelNode cancel) {
        l.add(new FieldInsnNode(Opcodes.GETSTATIC, "java/lang/Boolean", "FALSE", "Ljava/lang/Boolean;"));
        jump(l, Opcodes.IF_ACMPEQ, cancel);
    }

    private static void call(InsnList l, int opcode, String owner, String name, String desc) {
        l.add(new MethodInsnNode(opcode, owner, name, desc, false));
    }

    private static void jump(InsnList l, int opcode, LabelNode label) {
        l.add(new JumpInsnNode(opcode, label));
    }

    private static void gotoLabel(InsnList l, LabelNode label) {
        l.add(new JumpInsnNode(Opcodes.GOTO, label));
    }

    private static void constant(InsnList l, int value) {
        if (value == -1) {
            l.add(new InsnNode(Opcodes.ICONST_M1));
        } else if (value >= 0 && value <= 5) {
            l.add(new InsnNode(Opcodes.ICONST_0 + value));
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            l.add(new IntInsnNode(Opcodes.BIPUSH, value));
        } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            l.add(new IntInsnNode(Opcodes.SIPUSH, value));
        } else {
            l.add(new LdcInsnNode(value));
        }
    }

    private static MethodNode findMethod(ClassNode cn, String name, String desc) {
        for (MethodNode m : cn.methods) {
            if (m.name.equals(name) && m.desc.equals(desc)) {
                return m;
            }
        }
        return null;
    }

    private static AbstractInsnNode findInvoke(MethodNode m, String owner, String name, String desc, int occurrence) {
        int seen = 0;
        for (AbstractInsnNode insn : m.instructions) {
            if (insn instanceof MethodInsnNode call
                && call.owner.equals(owner)
                && call.name.equals(name)
                && (desc == null || call.desc.equals(desc))) {
                if (seen == occurrence) {
                    return insn;
                }
                seen++;
            }
        }
        return null;
    }

    /** The ALOAD that feeds the given invoke (the first instruction of its argument sequence). */
    private static AbstractInsnNode firstLoadBefore(MethodNode m, AbstractInsnNode invoke) {
        AbstractInsnNode prev = invoke == null ? null : invoke.getPrevious();
        return prev instanceof VarInsnNode ? prev : null;
    }
}
