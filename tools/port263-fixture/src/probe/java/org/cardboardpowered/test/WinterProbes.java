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
import org.bukkit.entity.Frostbite;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** The same public-API tests run on the pinned Paper reference and on Cardboard. */
final class WinterProbes {
    private static Location position(World world) {
        var spawn = world.getSpawnLocation();
        return new Location(world, (spawn.getBlockX() & ~15) + 8.5, world.getMaxHeight() - 24,
                (spawn.getBlockZ() & ~15) + 8.5);
    }

    static void verify(World world, Plugin plugin, BiConsumer<String, WorldRayTraceProbes.Checked> check) {
        var pos = position(world);
        check.accept("freezing-effect-cancel-add-change-remove", () -> {
            try (var scene = new Scene(plugin, pos)) {
                var pig = scene.pig;
                var type = PotionEffectType.FREEZING;
                var shortEffect = new PotionEffect(type, 80, 0);
                scene.cancel = true;
                pig.addPotionEffect(shortEffect);
                require(!pig.hasPotionEffect(type), "Cancelled Freezing was applied");
                scene.cancel = false;
                pig.addPotionEffect(shortEffect);
                require(pig.getPotionEffect(type).getDuration() == 80, "Missing initial Freezing effect");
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
        return Class.forName("org.cardboardpowered.test.WinterFixture");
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
        check.accept("jukebox-native-playlist-and-disc-conservation", () -> verifyPlaylist(world, pos));
        check.accept("brittle-ice-step-fade-cancellation", () -> verifyCracking(world, pos, plugin));
        check.accept("freeze-lock-native-growth-and-clear", () -> {
            try (var scene = new Scene(plugin, pos)) {
                var pig = scene.pig;
                var freeze = fixture().getMethod("freeze", Object.class, int.class);
                freeze.invoke(null, handle(pig), 11);
                require(pig.getFreezeTicks() == 11, "Unblocked native freeze failed");
                pig.lockFreezeTicks(true);
                freeze.invoke(null, handle(pig), 7);
                require(pig.getFreezeTicks() == 11, "Freeze lock allowed growth");
                freeze.invoke(null, handle(pig), 0);
                require(pig.getFreezeTicks() == 11, "Freeze lock allowed clearing");
                pig.lockFreezeTicks(false);
                freeze.invoke(null, handle(pig), 0);
                require(pig.getFreezeTicks() == 0, "Unlock did not allow clearing");
            }
        });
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
        check.accept("frostbite-melee-attack-effect-origin", () -> {
            var frost = world.spawn(pos, Frostbite.class);
            try (var scene = new Scene(plugin, pos.clone().add(1, 0, 0))) {
                var attack = fixture().getMethod("attack", Object.class, Object.class);
                require(Boolean.TRUE.equals(attack.invoke(null, handle(frost), handle(scene.pig))), "Native attack failed");
                require(scene.effects.size() == 1 && scene.pig.hasPotionEffect(PotionEffectType.FREEZING),
                        "Missing or duplicate Freezing");
                var event = scene.effects.getFirst();
                require(event.getCause() == EntityPotionEffectEvent.Cause.ATTACK && frost.equals(event.getSource()),
                        "Wrong melee effect cause or attacker");
            } finally {
                frost.remove();
            }
        });
        check.accept("winter-convert-both-directions-and-veto", () -> {
            Entity mob = world.spawn(pos, Zombie.class);
            try {
                mob = convert(plugin, mob, true);
                mob = convert(plugin, mob, false);
            } finally {
                mob.remove();
            }
        });
    }

    private static void verifyPlaylist(World world, Location pos) throws Exception {
        var base = pos.clone().add(0, 0, -3).getBlock();
        var top = base.getRelative(org.bukkit.block.BlockFace.UP);
        var oldBase = base.getState();
        var oldTop = top.getState();
        var next = fixture().getMethod("playNext", Object.class, int.class, int.class, int.class);
        var level = world.getClass().getMethod("getHandle").invoke(world);
        var a = org.bukkit.Material.MUSIC_DISC_13;
        var b = org.bukkit.Material.MUSIC_DISC_CAT;
        var other = org.bukkit.Material.DIRT;
        try {
            base.setType(org.bukkit.Material.JUKEBOX, false);
            top.setType(org.bukkit.Material.CHEST, false);
            var box = ((org.bukkit.block.Jukebox) base.getState()).getInventory();
            var chest = ((org.bukkit.block.Chest) top.getState()).getBlockInventory();
            chest.setItem(1, new org.bukkit.inventory.ItemStack(other, 7));
            chest.setItem(6, new org.bukkit.inventory.ItemStack(b));
            box.setRecord(new org.bukkit.inventory.ItemStack(a));
            for (int round = 0; round < 2; round++) {
                next.invoke(null, level, base.getX(), base.getY(), base.getZ());
                var playing = round == 0 ? b : a;
                var stored = round == 0 ? a : b;
                require(box.getRecord() != null && box.getRecord().getType() == playing,
                        "Wrong record after playlist transition " + round);
                int storedCount = 0;
                for (var item : chest.getContents()) {
                    if (item == null || item.getType().isAir()) continue;
                    if (item.getType() == stored) storedCount += item.getAmount();
                    else require(item.getType() == other, "Unexpected or duplicated disc " + item);
                }
                require(storedCount == 1 && chest.getItem(1).getType() == other && chest.getItem(1).getAmount() == 7,
                        "Playlist lost a disc or consumed an unrelated stack");
                require(world.getNearbyEntitiesByType(org.bukkit.entity.Item.class, base.getLocation(), 2).isEmpty(),
                        "Playlist ejected an item during automatic exchange");
            }
            chest.clear();
            box.setRecord(null);
        } finally {
            oldTop.update(true, false);
            oldBase.update(true, false);
        }
    }

    private static void verifyCracking(World world, Location pos, Plugin plugin) throws Exception {
        var step = fixture().getMethod("step", Object.class, int.class, int.class, int.class);
        var pig = world.spawn(pos, Pig.class);
        var frost = world.spawn(pos, Frostbite.class);
        class Gate implements Listener {
            int phase;
            org.bukkit.block.Block block;
            final List<String> calls = new ArrayList<>();
            @EventHandler public void change(EntityChangeBlockEvent event) {
                if (!block.equals(event.getBlock())) return;
                calls.add(pig.equals(event.getEntity()) ? "pig" : "other");
                if (phase == 1) event.setCancelled(true);
            }
            @EventHandler public void fade(BlockFadeEvent event) {
                if (!block.equals(event.getBlock())) return;
                calls.add("fade");
                if (phase == 2 || phase == 4) event.setCancelled(true);
            }
        }
        var gate = new Gate();
        var expected = List.of(List.of(), List.of("pig"), List.of("pig", "fade"), List.of("pig", "fade"),
                List.of("fade"), List.of("fade"));
        int[] ages = {0, 0, 0, 1, 3, -1};
        Bukkit.getPluginManager().registerEvents(gate, plugin);
        try {
            for (; gate.phase < ages.length; gate.phase++) {
                int phase = gate.phase;
                gate.calls.clear();
                var block = gate.block = pos.clone().add(phase - 3, -1, 3).getBlock();
                var saved = block.getState();
                try {
                    block.setBlockData(Bukkit.createBlockData("minecraft:brittle_ice[age=" + (phase >= 4 ? 3 : 0) + "]"), false);
                    int age = (int) step.invoke(null, handle(phase == 0 ? frost : pig), block.getX(), block.getY(), block.getZ());
                    require(age == ages[phase] && gate.calls.equals(expected.get(phase)),
                            "Brittle ice phase " + phase + " got age=" + age + " events=" + gate.calls);
                } finally {
                    saved.update(true, false);
                }
            }
        } finally {
            HandlerList.unregisterAll(gate);
            frost.remove();
            pig.remove();
        }
    }

    private static Entity convert(Plugin plugin, Entity original, boolean freezing) throws Exception {
        String reason = freezing ? "FROZEN" : "DROWNED";
        List<String> trace = new ArrayList<>();
        class Gate implements Listener {
            int stage;
            Entity target;
            @EventHandler public void transform(EntityTransformEvent event) {
                if (!original.equals(event.getEntity())) return;
                target = event.getTransformedEntity();
                trace.add("transform:" + event.getTransformReason());
                if (stage == 0) event.setCancelled(true);
            }
            @EventHandler public void spawn(CreatureSpawnEvent event) {
                if (!event.getEntity().equals(target)) return;
                trace.add("spawn:" + event.getSpawnReason());
                if (stage == 1) event.setCancelled(true);
            }
        }
        var gate = new Gate();
        var method = fixture().getMethod("convert", Object.class);
        Bukkit.getPluginManager().registerEvents(gate, plugin);
        boolean success = false;
        try (var observer = observe(original, trace, () -> false)) {
            for (; gate.stage < 3; gate.stage++) {
                trace.clear();
                var result = (UUID) method.invoke(null, handle(original));
                var expected = new ArrayList<>(List.of("transform:" + reason));
                if (gate.stage > 0) expected.add("spawn:" + reason);
                if (gate.stage > 1) expected.add("fabric-conversion");
                require(trace.equals(expected), "Wrong conversion order: " + trace + " expected " + expected);
                if (gate.stage < 2) {
                    require(result == null && original.isValid() && Bukkit.getEntity(gate.target.getUniqueId()) == null,
                            "Veto replaced or duplicated the original mob");
                } else {
                    require(result != null && !original.isValid() && gate.target.equals(Bukkit.getEntity(result))
                            && gate.target.getEntitySpawnReason().name().equals(reason)
                            && (gate.target instanceof Frostbite) == freezing, "Invalid conversion result");
                    success = true;
                    return gate.target;
                }
            }
            throw new AssertionError("Missing conversion");
        } finally {
            HandlerList.unregisterAll(gate);
            if (!success && gate.target != null && gate.target.isValid()) gate.target.remove();
        }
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
