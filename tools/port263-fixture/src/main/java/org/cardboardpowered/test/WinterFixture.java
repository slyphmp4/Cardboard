package org.cardboardpowered.test;

import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.zombie.Frostbite;

/** Fabric-side observations are restricted to one entity on the disposable server. */
public final class WinterFixture {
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
        ServerLivingEntityEvents.MOB_CONVERSION.register((previous, converted, context) -> {
            var active = watch;
            if (active != null && active.id.equals(previous.getUUID())) active.trace.accept("fabric-conversion");
        });
    }

    public static AutoCloseable observe(UUID target, Consumer<String> trace, BooleanSupplier veto) {
        if (watch != null) throw new IllegalStateException("Nested winter probe");
        watch = new Watch(target, trace, veto);
        return () -> watch = null;
    }

    public static UUID convert(Object source) {
        var mob = (Mob) source;
        var params = ConversionParams.single(mob, true, true);
        Mob result = mob instanceof Frostbite
                ? mob.convertTo(EntityTypes.ZOMBIE, params, zombie -> {})
                : mob.convertTo(EntityTypes.FROSTBITE, params, frost -> {});
        return result == null ? null : result.getUUID();
    }

    public static void freeze(Object target, int ticks) {
        var entity = (LivingEntity) target;
        if (ticks == 0) entity.clearFreeze();
        else entity.freezeForTicks(ticks);
    }

    public static boolean attack(Object source, Object target) {
        var attacker = (Frostbite) source;
        return attacker.doHurtTarget((ServerLevel) attacker.level(), (LivingEntity) target);
    }
}
