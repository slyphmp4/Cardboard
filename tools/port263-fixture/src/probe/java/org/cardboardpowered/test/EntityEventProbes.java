package org.cardboardpowered.test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Pig;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** The same public-API tests run on the pinned Paper reference and on Cardboard. */
final class EntityEventProbes {
    private static Location position(World world) {
        var spawn = world.getSpawnLocation();
        return new Location(world, (spawn.getBlockX() & ~15) + 8.5, world.getMaxHeight() - 24,
                (spawn.getBlockZ() & ~15) + 8.5);
    }

    static void verify(World world, Plugin plugin, BiConsumer<String, WorldRayTraceProbes.Checked> check) {
        var pos = position(world);
        check.accept("speed-effect-cancel-add-change-remove", () -> {
            try (var scene = new Scene(plugin, pos)) {
                var pig = scene.pig;
                var type = PotionEffectType.SPEED;
                var shortEffect = new PotionEffect(type, 80, 0);
                scene.cancel = true;
                pig.addPotionEffect(shortEffect);
                require(!pig.hasPotionEffect(type), "Cancelled Speed was applied");
                scene.cancel = false;
                pig.addPotionEffect(shortEffect);
                require(pig.getPotionEffect(type).getDuration() == 80, "Missing initial Speed effect");
                scene.cancel = true;
                pig.addPotionEffect(new PotionEffect(type, 200, 1));
                require(pig.getPotionEffect(type).getAmplifier() == 0, "Cancelled effect upgrade changed the target");
                pig.removePotionEffect(type);
                require(pig.hasPotionEffect(type), "Cancelled removal lost the effect");
                scene.cancel = false;
                pig.removePotionEffect(type);
                require(!pig.hasPotionEffect(type), "Allowed removal failed");
                require(scene.effects.stream().map(e -> e.getAction().name()).toList()
                        .equals(List.of("ADDED", "ADDED", "CHANGED", "REMOVED", "REMOVED")), "Wrong effect event sequence");
                for (var event : scene.effects) {
                    require(event.getCause() == EntityPotionEffectEvent.Cause.PLUGIN && event.getModifiedType().equals(type),
                            "Unexpected effect source or type " + event.getCause());
                }
                require(scene.damage.isEmpty(), "Applying an effect caused damage without a tick");
            }
        });
        check.accept("freeze-lock-and-explicit-writes", () -> {
            try (var scene = new Scene(plugin, pos)) {
                var pig = scene.pig;
                require(!pig.isFreezeTickingLocked(), "New pig already locked");
                pig.lockFreezeTicks(true);
                pig.setFreezeTicks(19);
                require(pig.isFreezeTickingLocked() && pig.getFreezeTicks() == 19, "Explicit write failed while locked");
                pig.lockFreezeTicks(false);
                require(!pig.isFreezeTickingLocked() && pig.getFreezeTicks() == 19, "Unlock changed ticks");
            }
        });
        check.accept("freezing-damage-cancel-edit-source", () -> {
            try (var scene = new Scene(plugin, pos)) {
                var pig = scene.pig;
                var source = DamageSource.builder(DamageType.FREEZE).build();
                var health = pig.getHealth();
                scene.cancel = true;
                pig.damage(3.0, source);
                require(scene.damage.size() == 1 && pig.getHealth() == health, "Cancelled freeze damage mutated health");
                scene.cancel = false;
                pig.damage(3.0, source);
                require(scene.damage.size() == 2 && pig.getHealth() == health - 1.0, "Edited damage did not reach the engine");
                for (var hit : scene.damage) {
                    require(hit.getCause() == EntityDamageEvent.DamageCause.FREEZE
                            && hit.getDamageSource().getDamageType().equals(DamageType.FREEZE), "Lost FREEZE damage identity");
                }
                require(pig.getLastDamageCause() == scene.damage.getLast(), "Wrong last damage event");
                require(scene.effects.isEmpty(), "Freeze damage fired an effect event");
            }
        });
    }

    private static Class<?> fixture() throws ClassNotFoundException {
        return Class.forName("org.cardboardpowered.test.DamageObserver");
    }

    private static Object handle(Entity entity) throws Exception {
        return entity.getClass().getMethod("getHandle").invoke(entity);
    }

    private static AutoCloseable observe(Entity entity, List<String> trace, BooleanSupplier veto) throws Exception {
        return (AutoCloseable) fixture().getMethod("observe", UUID.class, Consumer.class, BooleanSupplier.class)
                .invoke(null, entity.getUniqueId(), (Consumer<String>) trace::add, veto);
    }

    static void verifyNative(World world, Plugin plugin, BiConsumer<String, WorldRayTraceProbes.Checked> check) {
        var pos = position(world);
        check.accept("freezing-damage-fabric-bukkit-order", () -> {
            var veto = new java.util.concurrent.atomic.AtomicBoolean(true);
            try (var scene = new Scene(plugin, pos); var observer = observe(scene.pig, scene.trace, veto::get)) {
                var source = DamageSource.builder(DamageType.FREEZE).build();
                var health = scene.pig.getHealth();
                scene.cancel = true;
                scene.pig.damage(3.0, source);
                require(scene.trace.equals(List.of("bukkit")) && scene.pig.getHealth() == health, "Bukkit veto: " + scene.trace);
                scene.trace.clear();
                scene.cancel = false;
                scene.pig.damage(3.0, source);
                require(scene.trace.equals(List.of("bukkit", "fabric-damage:1.0"))
                        && scene.pig.getHealth() == health && scene.pig.getLastDamageCause() == null, "Fabric veto: " + scene.trace);
                scene.trace.clear();
                veto.set(false);
                scene.pig.damage(3.0, source);
                require(scene.trace.equals(List.of("bukkit", "fabric-damage:1.0", "fabric-after"))
                        && scene.pig.getHealth() == health - 1.0, "Allowed damage: " + scene.trace);
            }
        });
        check.accept("locked-freeze-native-clear-and-spawn-reason", () -> {
            try (var scene = new Scene(plugin, pos)) {
                var pig = scene.pig;
                require(pig.getEntitySpawnReason() == CreatureSpawnEvent.SpawnReason.CUSTOM, "Lost custom spawn reason");
                var nms = handle(pig);
                var clear = nms.getClass().getMethod("clearFreeze");
                var snow = Class.forName("org.cardboardpowered.test.Port263Fixture")
                        .getMethod("applyPowderSnow", Class.forName("net.minecraft.world.entity.Entity"));
                pig.setFreezeTicks(11);
                pig.lockFreezeTicks(true);
                snow.invoke(null, nms);
                require(pig.getFreezeTicks() == 11, "Powder snow advanced a locked counter");
                clear.invoke(nms);
                require(pig.getFreezeTicks() == 11, "Freeze lock allowed clearing");
                pig.lockFreezeTicks(false);
                snow.invoke(null, nms);
                require(pig.getFreezeTicks() == 12, "Unlock did not allow powder snow to increment the counter");
                clear.invoke(nms);
                require(pig.getFreezeTicks() == 0, "Unlock did not allow clearing");
            }
        });
    }

    private static final class Scene implements Listener, AutoCloseable {
        final List<String> trace = new ArrayList<>();
        final Pig pig;
        final List<EntityDamageEvent> damage = new ArrayList<>();
        final List<EntityPotionEffectEvent> effects = new ArrayList<>();
        boolean cancel;

        Scene(Plugin plugin, Location pos) {
            pig = pos.getWorld().spawn(pos, Pig.class);
            Bukkit.getPluginManager().registerEvents(this, plugin);
        }

        @EventHandler public void damage(EntityDamageEvent event) {
            if (!pig.equals(event.getEntity())) return;
            trace.add("bukkit");
            damage.add(event);
            if (cancel) event.setCancelled(true);
            else event.setDamage(1.0);
        }

        @EventHandler public void effect(EntityPotionEffectEvent event) {
            if (!pig.equals(event.getEntity())) return;
            effects.add(event);
            if (cancel) event.setCancelled(true);
        }

        @Override public void close() {
            HandlerList.unregisterAll(this);
            pig.remove();
        }
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
