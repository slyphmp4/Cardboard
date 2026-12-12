package org.cardboardpowered.util;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import net.minecraft.world.entity.Entity;

/**
 * Lets Bukkit plugins see permissions from a Fabric permissions provider (e.g. LuckPerms-Fabric).
 * Reflection also allows this hook to fail closed when the optional API cannot be loaded.
 * Callers gate on FabricLoader.isModLoaded("fabric-permissions-api-v0").
 */
public class PermissionHook {

    private static final MethodHandle CHECK = checkMethod();

    public static boolean hasPermission(Entity e, String permission) {
        MethodHandle m = CHECK;
        if (m == null) return false;
        try {
            return (boolean) m.invokeExact(e, permission);
        } catch (Throwable ex) {
            if (ex instanceof Error fatal && !(fatal instanceof LinkageError)) throw fatal;
            return false;
        }
    }

    private static MethodHandle checkMethod() {
        try {
            // getMethod resolves every overload, including legacy descriptors for
            // SharedSuggestionProvider which Minecraft 26.4 no longer ships.
            Class<?> api = Class.forName("me.lucko.fabric.api.permissions.v0.Permissions", false,
                    PermissionHook.class.getClassLoader());
            return MethodHandles.publicLookup().findStatic(api, "check",
                    MethodType.methodType(boolean.class, Entity.class, String.class));
        } catch (ReflectiveOperationException | LinkageError | SecurityException ex) {
            return null;
        }
    }

}
