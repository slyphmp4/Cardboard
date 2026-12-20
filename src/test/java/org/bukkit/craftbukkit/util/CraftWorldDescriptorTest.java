package org.bukkit.craftbukkit.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.cardboardpowered.bridge.world.level.LevelBridge;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Type;

class CraftWorldDescriptorTest {
    @Test
    void preserveWorldReturnTypeWhenRewritingPluginCalls() throws ReflectiveOperationException {
        String descriptor = Type.getMethodDescriptor(LevelBridge.class.getMethod("cardboard$getWorld"));
        assertEquals("()Lorg/bukkit/craftbukkit/CraftWorld;", descriptor);
        assertEquals(descriptor, Commodore.getOriginalOrRewrite(descriptor));
        assertEquals(descriptor, Commodore.getOriginalOrRewrite("()Lorg/bukkit/craftbukkit/v1_21_R7/CraftWorld;"));
    }
}
