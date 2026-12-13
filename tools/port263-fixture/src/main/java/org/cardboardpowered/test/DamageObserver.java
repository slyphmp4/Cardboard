package org.cardboardpowered.test;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;

/** Fabric-side observations are restricted to one entity on the disposable server. */
public final class DamageObserver {
    private record Watch(UUID id, Consumer<String> trace, BooleanSupplier veto) {}
    private static volatile Watch watch;

    static void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            var active = watch;
            if (active == null || !active.id.equals(entity.getUUID())) return true;
            active.trace.accept("fabric-damage:" + amount);
            return !active.veto.getAsBoolean();
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, amount, blocked) -> {
            var active = watch;
            if (active != null && active.id.equals(entity.getUUID())) active.trace.accept("fabric-after");
        });
    }

    public static AutoCloseable observe(UUID target, Consumer<String> trace, BooleanSupplier veto) {
        if (watch != null) throw new IllegalStateException("Nested damage probe");
        watch = new Watch(target, trace, veto);
        return () -> watch = null;
    }
}
