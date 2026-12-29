package org.cardboardpowered.util.nms;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

final class DedicatedServerAccessorTest {
    private static final String CRAFT_SERVER = "org/bukkit/craftbukkit/CraftServer";
    private static final String COMMON = "()Lnet/minecraft/server/MinecraftServer;";
    private static final String DEDICATED = "()Lnet/minecraft/server/dedicated/DedicatedServer;";

    private static MethodNode visit(String owner, String descriptor) {
        MethodNode result = new MethodNode();
        new ReflectionMethodVisitor(Opcodes.ASM9, result, "WorldEdit")
                .visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, "getServer", descriptor, false);
        return result;
    }

    @Test void worldEditUsesTheSharedAccessorAndPreservesTheRequestedStackType() {
        var code = visit(CRAFT_SERVER, DEDICATED).instructions;
        assertEquals(2, code.size());
        var call = (MethodInsnNode) code.getFirst();
        assertEquals(Opcodes.INVOKEVIRTUAL, call.getOpcode());
        assertEquals(CRAFT_SERVER, call.owner);
        assertEquals("getServer", call.name);
        assertEquals(COMMON, call.desc);
        var cast = (TypeInsnNode) code.getLast();
        assertEquals(Opcodes.CHECKCAST, cast.getOpcode());
        assertEquals("net/minecraft/server/dedicated/DedicatedServer", cast.desc);
    }

    @Test void leavesIntegratedAndUnrelatedAccessorsAlone() {
        var integrated = visit(CRAFT_SERVER, COMMON).instructions;
        assertEquals(1, integrated.size());
        assertEquals(COMMON, ((MethodInsnNode) integrated.getFirst()).desc);
        var other = visit("org/bukkit/OtherServer", DEDICATED).instructions;
        assertEquals(1, other.size());
        assertEquals(DEDICATED, ((MethodInsnNode) other.getFirst()).desc);
    }
}
