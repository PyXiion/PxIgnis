package ru.pyxiion.ignis.paperhook;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/** Resolves frame types from class resources without loading Minecraft classes during transformation. */
final class HookClassWriter extends ClassWriter {
    private final ClassLoader loader;
    private final Map<String, ClassReader> classes = new HashMap<>();

    HookClassWriter(int flags) {
        super(flags);
        loader = HookAgent.transformLoader();
    }

    @Override protected String getCommonSuperClass(String a, String b) {
        if (a.equals(b)) return a;
        if (a.startsWith("[") || b.startsWith("[")) return "java/lang/Object";
        if (isAssignable(a, b)) return a;
        if (isAssignable(b, a)) return b;
        ClassReader left = read(a);
        if ((left.getAccess() & Opcodes.ACC_INTERFACE) != 0 ||
                (read(b).getAccess() & Opcodes.ACC_INTERFACE) != 0) return "java/lang/Object";
        String parent = left.getSuperName();
        while (parent != null) {
            if (isAssignable(parent, b)) return parent;
            parent = read(parent).getSuperName();
        }
        return "java/lang/Object";
    }

    private boolean isAssignable(String target, String type) {
        if (target.equals(type) || target.equals("java/lang/Object")) return true;
        ArrayDeque<String> pending = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        pending.add(type);
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            if (!seen.add(current)) continue;
            if (target.equals(current)) return true;
            ClassReader info = read(current);
            if (info.getSuperName() != null) pending.add(info.getSuperName());
            for (String iface : info.getInterfaces()) pending.add(iface);
        }
        return false;
    }

    private ClassReader read(String name) {
        ClassReader cached = classes.get(name);
        if (cached != null) return cached;
        String resource = name + ".class";
        try (InputStream stream = loader == null
                ? ClassLoader.getSystemResourceAsStream(resource) : loader.getResourceAsStream(resource)) {
            if (stream == null) throw new IllegalStateException("Cannot resolve class hierarchy for " + name);
            ClassReader result = new ClassReader(stream);
            classes.put(name, result);
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read class hierarchy for " + name, e);
        }
    }
}
