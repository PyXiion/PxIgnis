package ru.pyxiion.ignis.paperhook;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Rewrites the single {@code BlockItem.placeBlock(BlockPlaceContext, BlockState)}
 * invocation inside {@code BlockItem.place} to an invokedynamic guarded by
 * {@link HookBridge#blockPlaceAllowed(Object, Object)} (which dispatches
 * {@code "block.place"} with {@code [context, blockstate]}): {@code null} or
 * {@code true} from the handler runs the original call, {@link Boolean#FALSE}
 * makes it return {@code false} without placing, so {@code place} answers FAIL.
 *
 * <p>Matching the call site inside {@code place} (not inside {@code placeBlock})
 * matters: overrides such as BedItem skip {@code super.placeBlock}, and
 * DoubleHighBlockItem sets its upper half before calling it.
 *
 * <p>Returns {@code null} for non-targets and when the target does not contain
 * exactly one matching invocation, so the orchestrator can fail loudly.
 */
public final class PlacementTransformer {
    static final String TARGET = "net/minecraft/world/item/BlockItem";
    private static final String CONTEXT = "Lnet/minecraft/world/item/context/BlockPlaceContext;";
    private static final String STATE = "Lnet/minecraft/world/level/block/state/BlockState;";
    private static final String PLACE_DESC =
            "(" + CONTEXT + ")Lnet/minecraft/world/InteractionResult;";
    private static final String PLACE_BLOCK_DESC = "(" + CONTEXT + STATE + ")Z";
    private static final String INDY_DESC = "(L" + TARGET + ";" + CONTEXT + STATE + ")Z";
    private static final Handle BOOTSTRAP = new Handle(
            Opcodes.H_INVOKESTATIC,
            "ru/pyxiion/ignis/paperhook/HookBridge",
            "bootstrap",
            "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;"
                    + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
            false);

    private PlacementTransformer() {
    }

    public static boolean isTarget(String internalClassName) {
        return TARGET.equals(internalClassName);
    }

    public static byte[] transform(String internalClassName, byte[] bytes) {
        if (!TARGET.equals(internalClassName)) {
            return null;
        }
        ClassReader reader = new ClassReader(bytes);
        // Flags 0: keep the original frames/maxima untouched. The invokedynamic has
        // the same stack effect as the invokevirtual it replaces.
        ClassWriter writer = new ClassWriter(reader, 0);
        int[] matches = {0};
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                MethodVisitor parent = super.visitMethod(access, name, descriptor, signature, exceptions);
                if (!name.equals("place") || !descriptor.equals(PLACE_DESC)) {
                    return parent;
                }
                return new MethodVisitor(Opcodes.ASM9, parent) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String methodName,
                                                String methodDescriptor, boolean isInterface) {
                        if (opcode == Opcodes.INVOKEVIRTUAL
                                && owner.equals(TARGET)
                                && methodName.equals("placeBlock")
                                && methodDescriptor.equals(PLACE_BLOCK_DESC)) {
                            matches[0]++;
                            super.visitInvokeDynamicInsn("ignisPlaceBlock", INDY_DESC, BOOTSTRAP);
                        } else {
                            super.visitMethodInsn(opcode, owner, methodName, methodDescriptor, isInterface);
                        }
                    }
                };
            }
        }, 0);
        return matches[0] == 1 ? writer.toByteArray() : null;
    }
}
