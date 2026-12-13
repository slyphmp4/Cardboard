package org.cardboardpowered.ci;

import io.papermc.paper.world.chunk.ChunkGenerationState;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Cushion;
import org.bukkit.entity.boat.PoplarBoat;
import org.bukkit.entity.boat.PoplarChestBoat;
import org.bukkit.inventory.BrewingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.plugin.java.JavaPlugin;

/** Runs against a disposable server; failures must fail the surrounding smoke. */
public final class Port263Probe extends JavaPlugin {
    private Chunk ticket;

    @Override
    public void onEnable() {
        getServer().getScheduler().runTask(this, () -> {
            try {
                World world = Bukkit.getWorlds().getFirst();
                var spawn = world.getSpawnLocation();
                int x = spawn.getBlockX() >> 4;
                int z = spawn.getBlockZ() >> 4;
                require(world.addPluginChunkTicket(x, z, this), "Unable to keep the test chunk loaded");
                ticket = world.getChunkAt(x, z);
                getServer().getScheduler().runTaskLater(this, () -> awaitTicking(100), 20L);
            } catch (Throwable failure) {
                fail(failure);
            }
        });
    }

    private void awaitTicking(int remaining) {
        // A FULL chunk can still be waiting for its neighbours. Wait for block
        // ticks and entity queries before placing water or firing the dispenser.
        var level = ticket.getLoadLevel();
        if (level == Chunk.LoadLevel.TICKING || level == Chunk.LoadLevel.ENTITY_TICKING) {
            verify();
        } else if (remaining > 0) {
            getServer().getScheduler().runTaskLater(this, () -> awaitTicking(remaining - 1), 1L);
        } else {
            fail(new AssertionError("Spawn chunk never started ticking, level=" + level));
        }
    }

    @Override
    public void onDisable() {
        if (ticket != null) ticket.getWorld().removePluginChunkTicket(ticket.getX(), ticket.getZ(), this);
    }

    private void verify() {
        try {
            require(Bukkit.getMinecraftVersion().equals("26.3"), "Wrong Minecraft version");
            require(Bukkit.getBukkitVersion().startsWith("26.3"), "Wrong API version");
            World world = Bukkit.getWorlds().getFirst();
            var location = new org.bukkit.Location(world, (ticket.getX() << 4) + 8.5,
                    world.getMaxHeight() - 24, (ticket.getZ() << 4) + 8.5);
            verifyBlockEvents(world, location.getBlock());
            Cushion cushion = world.spawn(location, Cushion.class);
            try {
                cushion.setColor(DyeColor.PURPLE);
                require(cushion.getColor() == DyeColor.PURPLE, "Cushion colour did not round-trip");
            } finally {
                cushion.remove();
            }
            PoplarBoat boat = world.spawn(location, PoplarBoat.class);
            try {
                require(boat.getBoatMaterial() == Material.POPLAR_BOAT, "Wrong poplar boat material");
            } finally {
                boat.remove();
            }
            PoplarChestBoat chestBoat = world.spawn(location, PoplarChestBoat.class);
            try {
                require(chestBoat.getBoatMaterial() == Material.POPLAR_CHEST_BOAT, "Wrong poplar chest boat material");
            } finally {
                chestBoat.remove();
            }

            NamespacedKey key = new NamespacedKey(this, "brewing");
            var recipe = new BrewingRecipe(key, new ItemStack(Material.POTION),
                    new RecipeChoice.MaterialChoice(Material.GLASS_BOTTLE),
                    new RecipeChoice.MaterialChoice(Material.DIAMOND));
            try {
                require(Bukkit.addRecipes(List.of(recipe)), "Brewing recipe was not added");
                require(Bukkit.hasRecipe(key), "Brewing recipe is missing");
                require(Bukkit.getRecipe(key) instanceof BrewingRecipe, "Brewing recipe conversion failed");
                require(Bukkit.removeRecipes(List.of(key)), "Brewing recipe was not removed");
                require(!Bukkit.hasRecipe(key), "Removed brewing recipe remains visible");
            } finally {
                Bukkit.removeRecipe(key);
            }

            // Both the legacy and new 26.3 overloads must reach packet construction.
            world.spawnParticle(Particle.FLAME, location, 1);
            world.spawnParticle(Particle.FLAME, List.of(), null, location.x(), location.y(), location.z(),
                    1, 0, 0, 0, 0, 0, 0, null, false, Particle.RandomizationType.ALTERNATIVE);
            location.getChunk();
            require(world.getChunkGenerationState(location.getBlockX() >> 4, location.getBlockZ() >> 4)
                    == ChunkGenerationState.GENERATED, "Loaded chunk was not fully generated");
            int distantX = 1_000_000;
            int distantZ = 1_000_000;
            require(!world.isChunkGenerated(distantX, distantZ), "Legacy query reported an absent chunk as generated");
            require(!world.loadChunk(distantX, distantZ, false), "loadChunk(generate=false) accepted absent terrain");
            require(!world.isChunkGenerated(distantX, distantZ) && !world.isChunkLoaded(distantX, distantZ),
                    "A read-only query or failed load created a chunk");
            AtomicBoolean completed = new AtomicBoolean();
            world.getChunkGenerationStateAsync(distantX, distantZ).whenComplete((state, error) ->
                    getServer().getScheduler().runTask(this, () -> {
                try {
                    if (error != null) throw new AssertionError("Async chunk query failed", error);
                    require(state == ChunkGenerationState.NOT_GENERATED, "Distant chunk unexpectedly exists");
                    require(!world.isChunkLoaded(distantX, distantZ), "Query loaded a chunk");
                    verifyWaterFlow(world, () -> {
                        completed.set(true);
                        getLogger().info("PORT_263_PROBE_OK");
                    });
                } catch (Throwable failure) {
                    fail(failure);
                }
            }));
            getServer().getScheduler().runTaskLater(this, () -> {
                if (!completed.get()) fail(new AssertionError("Async chunk or fluid probe did not complete"));
            }, 200L);
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    private void verifyBlockEvents(World world, org.bukkit.block.Block block) {
        var item = new ItemStack(Material.SNOWBALL, 2);
        var saved = block.getState();
        class Dispenses implements org.bukkit.event.Listener {
            int calls;
            int launches;
            org.bukkit.entity.Snowball launched;
            int shearCalls;
            boolean cancel = true;
            boolean cancelShear = true;
            @org.bukkit.event.EventHandler
            public void shear(org.bukkit.event.block.BlockShearEntityEvent event) {
                if (!event.getBlock().equals(block)) return;
                shearCalls++;
                event.setCancelled(cancelShear);
            }
            @org.bukkit.event.EventHandler
            public void launch(org.bukkit.event.entity.ProjectileLaunchEvent event) {
                if (event.getEntity() instanceof org.bukkit.entity.Snowball ball) {
                    launches++;
                    launched = ball;
                }
            }
            @org.bukkit.event.EventHandler
            public void dispense(org.bukkit.event.block.BlockDispenseEvent event) {
                if (!event.getBlock().equals(block)) return;
                calls++;
                event.setCancelled(cancel);
                event.setVelocity(new org.bukkit.util.Vector(0, 1, 0));
            }
        }
        var events = new Dispenses();
        try {
            block.setType(Material.JUKEBOX, false);
            var box = (org.bukkit.block.Jukebox) block.getState();
            box.getSnapshotInventory().setRecord(new ItemStack(Material.MUSIC_DISC_13));
            require(box.getInventory().getRecord() == null, "Snapshot wrote directly to the live jukebox");
            require(box.update(true, false), "Jukebox update failed");
            require(box.getInventory().getRecord().getType() == Material.MUSIC_DISC_13, "Jukebox lost its record");
            box.getInventory().setRecord(null);
            require(box.getInventory().getRecord() == null, "Jukebox removal left an item behind");

            block.setType(Material.DISPENSER, false);
            var dispenser = (org.bukkit.block.Dispenser) block.getState();
            var inventory = dispenser.getInventory();
            inventory.setItem(0, item);
            Bukkit.getPluginManager().registerEvents(events, this);
            require(dispenser.dispense() && events.calls == 1, "Expected a single cancelled dispense event");
            require(inventory.getItem(0).getAmount() == 2, "Cancelled dispense consumed an item");
            require(events.launches == 0 && world.getNearbyEntitiesByType(org.bukkit.entity.Snowball.class, block.getLocation(), 3).isEmpty(),
                    "Cancelled dispense spawned a snowball");
            events.cancel = false;
            require(dispenser.dispense() && events.calls == 2, "Expected a single successful dispense event");
            require(inventory.getItem(0).getAmount() == 1, "Incorrect successful dispense count");
            var balls = world.getNearbyEntitiesByType(org.bukkit.entity.Snowball.class, block.getLocation(), 3);
            try {
                require(balls.size() == 1 && events.launches == 1, "Expected one dispensed snowball, launches=" + events.launches
                        + ", nearby=" + world.getNearbyEntities(block.getLocation(), 3, 3, 3).stream().map(org.bukkit.entity.Entity::getType).toList());
                var ball = balls.iterator().next();
                require(ball.equals(events.launched) && ball.isValid(), "Launched snowball did not enter the world");
                require(ball.getShooter() instanceof org.bukkit.projectiles.BlockProjectileSource source
                        && block.equals(source.getBlock()), "Missing dispenser shooter");
                require(ball.getVelocity().getY() > 0.5, "Dispense velocity change was ignored");
            } finally {
                balls.forEach(org.bukkit.entity.Entity::remove);
            }
            inventory.clear();
            inventory.setItem(0, new ItemStack(Material.SHEARS));
            events.cancel = true;
            require(dispenser.dispense() && events.calls == 3, "Duplicate shears dispense event");
            require(inventory.getItem(0).getType() == Material.SHEARS, "Cancelled shears changed the slot");
            events.cancel = false;
            var facing = ((org.bukkit.block.data.Directional) block.getBlockData()).getFacing();
            var sheep = world.spawn(block.getRelative(facing).getLocation().add(0.5, 0, 0.5), org.bukkit.entity.Sheep.class);
            try {
                sheep.setAdult();
                sheep.setSheared(false);
                var shears = inventory.getItem(0).clone();
                require(dispenser.dispense() && events.calls == 4 && events.shearCalls == 1, "Missing or duplicate shear event");
                require(!sheep.isSheared() && shears.equals(inventory.getItem(0)), "Cancelled shear changed sheep or shears");
                events.cancelShear = false;
                require(dispenser.dispense() && events.calls == 5 && events.shearCalls == 2, "Wrong second shear count");
                require(sheep.isSheared() && !shears.equals(inventory.getItem(0)), "Allowed shear did not consume durability");
            } finally {
                sheep.remove();
            }
            inventory.clear();
        } finally {
            org.bukkit.event.HandlerList.unregisterAll(events);
            saved.update(true, false);
        }
        getLogger().info("PORT_263_BLOCKS_OK");
    }

    private void verifyWaterFlow(World world, Runnable complete) {
        var spawn = world.getSpawnLocation();
        var source = world.getBlockAt((spawn.getBlockX() & ~15) + 8, world.getMaxHeight() - 8,
                (spawn.getBlockZ() & ~15) + 8);
        var target = source.getRelative(0, -1, 0);
        var saved = new java.util.ArrayList<org.bukkit.block.BlockState>();
        class Gate implements org.bukkit.event.Listener {
            int calls;
            @org.bukkit.event.EventHandler
            public void flow(org.bukkit.event.block.BlockFromToEvent event) {
                if (event.getBlock().equals(source) && event.getToBlock().equals(target)) {
                    calls++;
                    event.setCancelled(true);
                }
            }
        }
        var gate = new Gate();
        Runnable cleanup = () -> {
            org.bukkit.event.HandlerList.unregisterAll(gate);
            for (var state : saved.reversed()) state.update(true, false);
        };
        try {
            // Seal a vertical channel so no other source can fill the cell under test.
            for (int y = -2; y <= 0; y++) for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                var cell = source.getRelative(x, y, z);
                saved.add(cell.getState());
                cell.setType(x == 0 && z == 0 && y > -2 ? Material.AIR : Material.STONE, false);
            }
            source.setType(Material.WATER, true);
            getServer().getScheduler().runTaskLater(this, () -> {
                try {
                    require(target.getType() == Material.WATER, "Water did not spread without listeners");
                    source.setType(Material.AIR, false);
                    target.setType(Material.AIR, false);
                    Bukkit.getPluginManager().registerEvents(gate, this);
                    source.setType(Material.WATER, true);
                    getServer().getScheduler().runTaskLater(this, () -> {
                        try {
                            require(gate.calls > 0 && target.isEmpty() && source.getType() == Material.WATER,
                                    "Cancelled water flow changed a block or did not fire");
                            getLogger().info("PORT_263_FLOW_OK cancelled=" + gate.calls);
                            complete.run();
                        } catch (Throwable failure) {
                            fail(failure);
                        } finally {
                            cleanup.run();
                        }
                    }, 16L);
                } catch (Throwable failure) {
                    cleanup.run();
                    fail(failure);
                }
            }, 16L);
        } catch (RuntimeException | Error failure) {
            cleanup.run();
            throw failure;
        }
    }

    private void fail(Throwable failure) {
        getLogger().log(java.util.logging.Level.SEVERE, "PORT_263_PROBE_FAIL", failure);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
