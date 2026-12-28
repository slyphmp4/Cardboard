package org.cardboardpowered.test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only plugin. Loaded on a disposable, whitelisted loopback server. */
public final class ReleaseProbe extends JavaPlugin implements Listener {
    private static final UUID GUEST = UUID.nameUUIDFromBytes("OfflinePlayer:DirectGuest".getBytes(StandardCharsets.UTF_8));
    private final String stack = System.getProperty("cardboard.testStack", "");
    private final boolean clover = stack.equals("clover");
    private final boolean carpet = stack.equals("carpet");
    private final boolean restart = Boolean.getBoolean("cardboard.testRestart");
    private final java.util.concurrent.atomic.AtomicBoolean denyOnce =
            new java.util.concurrent.atomic.AtomicBoolean(stack.equals("velocity") && !restart);
    private final boolean legacyGraves = Boolean.getBoolean("cardboard.legacyGraves");
    private int joins, quits, deaths, respawns, graveXpPlans;
    private boolean cancel;
    private Location graveSite;

    private static void require(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }

    @Override public void onEnable() {
        if (stack.equals("travel")) {
            Bukkit.getPluginManager().registerEvents(new TravelProbe(this, GUEST, restart), this);
            return;
        }
        require(List.of("clover", "carpet", "velocity", "worldedit").contains(stack), "Missing test stack");
        Bukkit.getPluginManager().registerEvents(this, this);
    }

    @EventHandler public void onLogin(AsyncPlayerPreLoginEvent event) {
        if (GUEST.equals(event.getUniqueId()) && denyOnce.compareAndSet(true, false)) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, net.kyori.adventure.text.Component.text("Release check"));
            getLogger().info("STACK_DENIED_ONCE");
        }
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        require(GUEST.equals(player.getUniqueId()) && !player.isOp(), "Guest identity or permission mismatch");
        if (clover) {
            for (String name : List.of("CloverGraves", "CloverChat", "CloverRep", "CloverReports", "CloverBadges",
                                        "CloverCheck", "UltraPermissions", "TAB", "PlaceholderAPI")) {
                require(Bukkit.getPluginManager().isPluginEnabled(name), "Disabled plugin: " + name);
            }
            var check = Bukkit.getPluginCommand("clovercheck:check");
            require(check != null && check.getPlugin() == Bukkit.getPluginManager().getPlugin("CloverCheck"),
                    "Missing CloverCheck command");
            require(!player.hasPermission("clovercheck.use"), "Guest inherited staff permissions");
            player.addAttachment(this, "axgraves.allowgraves", true);
            player.addAttachment(this, "cloverchat.chat.use", true);
            player.updateCommands();
        }
        getLogger().info("STACK_JOIN " + player.getUniqueId() + " round=" + ++joins);
    }

    @EventHandler public void onQuit(PlayerQuitEvent event) {
        require(GUEST.equals(event.getPlayer().getUniqueId()), "Unexpected player quit");
        getLogger().info("STACK_QUIT round=" + ++quits);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent event) {
        if (cancel) {
            event.setReviveHealth(12);
            event.setCancelled(true);
            return;
        }
        deaths++;
        getLogger().info("STACK_DEATH round=" + joins);
        if (restart && carpet) {
            require(event.getKeepInventory() == (joins == 1) && event.getKeepLevel() == (joins == 1),
                    "Death event did not inherit keepInventory");
            return;
        }
        event.deathMessage(null);
        if (carpet) {
            event.getDrops().clear();
            if (joins == 1) {
                event.setDroppedExp(7);
                event.setNewLevel(3);
                event.setNewTotalExp(27);
                event.getItemsToKeep().add(event.getEntity().getInventory().getItemInOffHand().clone());
            } else {
                event.setKeepInventory(true);
                event.setKeepLevel(true);
                event.setDroppedExp(35);
                event.setShouldDropExperience(false);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGraveDeath(PlayerDeathEvent event) {
        if (!clover || legacyGraves) return;
        require(!event.getKeepLevel() && event.getNewLevel() == 0 && event.getNewExp() == 0
                && event.getNewTotalExp() == 0 && event.getDroppedExp() == 0
                && !event.shouldDropExperience(), "CloverGraves did not schedule an XP reset");
        graveXpPlans++;
    }

    @EventHandler public void onRespawn(PlayerRespawnEvent event) {
        if (graveSite != null) event.setRespawnLocation(graveSite);
        getLogger().info("STACK_RESPAWN round=" + ++respawns);
    }

    private static int count(ItemStack[] items, Material type) {
        return Arrays.stream(items).filter(i -> i != null && i.getType() == type).mapToInt(ItemStack::getAmount).sum();
    }

    private static void check(Player player, int diamonds, int gold, int level) {
        ItemStack[] items = player.getInventory().getContents();
        int d = count(items, Material.DIAMOND), g = count(items, Material.GOLD_INGOT);
        require(d == diamonds && g == gold && player.getLevel() == level && player.getExp() == 0,
                "Unexpected state: diamonds=" + d + " gold=" + g + " level=" + player.getLevel() + " progress=" + player.getExp());
    }

    private static void seed(Player player) {
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        player.getInventory().setItemInOffHand(new ItemStack(Material.GOLD_INGOT, 2));
        player.setLevel(10);
        player.setExp(0);
        player.setTotalExperience(160);
        check(player, 3, 2, 10);
    }

    private static void checkDrops(Player player, int expected) {
        checkDrops(player, expected, 0, 0);
    }

    private static void checkDrops(Player player, int expected, int diamonds, int gold) {
        int xp = 0;
        for (ExperienceOrb orb : player.getWorld().getEntitiesByClass(ExperienceOrb.class)) {
            xp += orb.getExperience() * orb.getCount();
            orb.remove();
        }
        require(xp == expected, "Expected " + expected + " XP on ground, got " + xp);
        for (Item item : player.getWorld().getEntitiesByClass(Item.class)) {
            ItemStack stack = item.getItemStack();
            if (stack.getType() == Material.DIAMOND) diamonds -= stack.getAmount();
            else if (stack.getType() == Material.GOLD_INGOT) gold -= stack.getAmount();
            else continue;
            item.remove();
        }
        require(diamonds == 0 && gold == 0, "Mismatch in dropped items: " + diamonds + ", " + gold);
    }

    private void die(Player player) {
        if (restart) {
            check(player, 3, 2, 10);
            require(player.getWorld().setGameRule(org.bukkit.GameRules.KEEP_INVENTORY, joins == 1),
                    "Cannot set keepInventory");
        } else {
            seed(player);
        }
        DamageSource source = DamageSource.builder(DamageType.GENERIC).build();
        if (carpet && !restart && joins == 1) {
            cancel = true;
            try {
                player.kill(source);
            } finally {
                cancel = false;
            }
            require(player.getHealth() == 12, "Cancelled death did not revive the guest");
            check(player, 3, 2, 10);
            checkDrops(player, 0);
        }
        graveSite = player.getLocation();
        player.kill(source);
        require(player.getHealth() <= 0 && deaths == joins, "Missing or duplicate death event");
        if (restart) {
            if (joins == 1) checkDrops(player, 0);
            else checkDrops(player, 70, 3, 2);
            getLogger().info("STACK_DEFAULT_DROPS_PASS keepInventory=" + (joins == 1));
            return;
        }
        checkDrops(player, carpet && joins == 1 ? 7 : 0);
        if (clover) {
            if (legacyGraves) {
                // 2.2.0 zeroes the live player inside the death listener.
                check(player, 0, 0, 0);
            } else {
                // 2.3.1 sets PlayerDeathEvent's respawn values. The dead player's
                // original level remains visible until ServerPlayer.reset().
                require(graveXpPlans == 1, "Missing or duplicate grave XP plan");
                check(player, 0, 0, 10);
                require(player.getTotalExperience() == 160, "XP changed before respawn");
            }
        }
        if (carpet && joins == 1) check(player, 0, 2, 10);
    }

    private List<?> graves() throws ReflectiveOperationException {
        var loader = Bukkit.getPluginManager().getPlugin("CloverGraves").getClass().getClassLoader();
        Class<?> registry = loader.loadClass("com.slyph.clovergraves.grave.SpawnedGraves");
        return (List<?>) registry.getMethod("getGraves", UUID.class).invoke(null, GUEST);
    }

    private void grave(Player player, boolean collect) throws ReflectiveOperationException {
        check(player, 0, 0, 0);
        require(player.getTotalExperience() == 0, "Total XP leaked through respawn or reconnect");
        var all = graves();
        require(all.size() == 1, "Expected one active grave, got " + all.size());
        Object grave = all.getFirst();
        Class<?> type = grave.getClass();
        require((int) type.getMethod("getStoredXP").invoke(grave) == 160, "Wrong grave XP");
        Object contents = type.getMethod("contents").invoke(grave);
        var items = (ItemStack[]) contents.getClass().getMethod("items").invoke(contents);
        require(count(items, Material.DIAMOND) == 3 && count(items, Material.GOLD_INGOT) == 2, "Wrong grave contents");
        if (collect) {
            Location location = (Location) type.getMethod("getLocation").invoke(grave);
            require(player.teleport(location.clone().add(0, 1, 0)), "Cannot reach grave");
            var interact = type.getMethod("interact", Player.class, EquipmentSlot.class);
            player.setSneaking(true);
            try {
                interact.invoke(grave, player, EquipmentSlot.HAND);
                interact.invoke(grave, player, EquipmentSlot.HAND);
            } finally {
                player.setSneaking(false);
            }
            require(graves().isEmpty(), "Claimed grave still active");
            check(player, 3, 2, 10);
            // 2.2.0 restores the spendable level/progress only. 2.3.1 also
            // restores Bukkit's separate total-experience counter.
            if (!legacyGraves) require(player.getTotalExperience() == 160, "Grave recovery changed total XP");
            getLogger().info("STACK_GRAVE_RECOVERED diamonds=3 gold=2 xp=160");
        }
    }

    // Exercise the exact pinned plugin APIs without linking them into the mod.
    private void cloverServices(Player player) throws ReflectiveOperationException {
        var plugins = Bukkit.getPluginManager();
        checkPermissions(player);
        var rep = plugins.getPlugin("CloverRep");
        var scores = rep.getClass().getMethod("getReputationManager").invoke(rep);
        Object value = scores.getClass().getMethod("getReputation", UUID.class).invoke(scores, player.getUniqueId());
        var placeholders = plugins.getPlugin("PlaceholderAPI").getClass().getClassLoader()
                .loadClass("me.clip.placeholderapi.PlaceholderAPI");
        Object text = placeholders.getMethod("setPlaceholders", org.bukkit.OfflinePlayer.class, String.class)
                .invoke(null, player, "%cloverrep_reputation_raw%");
        require(value.toString().equals(text), "CloverRep placeholder disagrees with player data");

        var loader = plugins.getPlugin("TAB").getClass().getClassLoader();
        var tab = loader.loadClass("me.neznamy.tab.api.TabAPI");
        var api = tab.getMethod("getInstance").invoke(null);
        var viewer = tab.getMethod("getPlayer", UUID.class).invoke(api, player.getUniqueId());
        var entry = loader.loadClass("me.neznamy.tab.api.TabPlayer");
        require(viewer != null && GUEST.equals(entry.getMethod("getUniqueId").invoke(viewer))
                && player.getName().equals(entry.getMethod("getName").invoke(viewer)), "Missing guest in TAB");

        var reports = plugins.getPlugin("CloverReports");
        var db = reports.getClass().getMethod("getDatabaseManager").invoke(reports);
        require(Boolean.TRUE.equals(db.getClass().getMethod("isSqliteStorage").invoke(db)), "Expected local SQLite");
        var cases = reports.getClass().getMethod("getReportManager").invoke(reports);
        var type = cases.getClass();
        String writer = "FixtureWriter", target = "FixtureTarget";
        if (!restart && joins == 1) {
            require(Boolean.TRUE.equals(type.getMethod("addReport", String.class, String.class, String.class)
                    .invoke(cases, writer, target, "CI storage test")), "Failed to write local report");
        }
        require(Boolean.TRUE.equals(type.getMethod("hasActiveReport", String.class, String.class)
                        .invoke(cases, writer, target))
                && Integer.valueOf(1).equals(type.getMethod("getActiveReportCount", String.class).invoke(cases, target)),
                "Local report missing or duplicated");
        getLogger().info("STACK_CLOVER_SERVICES_PASS round=" + joins + " restart=" + restart);
    }

    private void checkPermissions(Player player) throws ReflectiveOperationException {
        var loader = Bukkit.getPluginManager().getPlugin("UltraPermissions").getClass().getClassLoader();
        var api = loader.loadClass("me.TechsCode.UltraPermissions.UltraPermissions").getMethod("getAPI").invoke(null);
        var users = api.getClass().getMethod("getUsers").invoke(api);
        var user = ((java.util.Optional<?>) users.getClass().getMethod("uuid", UUID.class)
                .invoke(users, player.getUniqueId())).orElseThrow();
        String name = "PortProbe";
        var memberships = user.getClass().getMethod("getActiveGroups").invoke(user);
        var group = (java.util.Optional<?>) memberships.getClass().getMethod("name", String.class).invoke(memberships, name);

        // The middle two visits are separated by a server restart. A grant in
        // another world must never confer the corresponding staff command here.
        boolean granted = restart ? joins == 1 : joins == 2;
        var check = Bukkit.getPluginCommand("clovercheck:check");
        var options = check.tabComplete(player, "check", new String[]{""});
        require(group.isPresent() == granted && player.hasPermission("clovercheck.list") == granted
                        && options.contains("list") == granted && !options.contains("status")
                        && !player.hasPermission("clovercheck.status"),
                "Wrong UltraPermissions membership, world context or CloverCheck suggestions: " + options);
        if (granted) require(check.execute(player, "check", new String[]{"list"}), "CloverCheck list failed");
        if (!restart && joins == 1) {
            var builder = api.getClass().getMethod("newGroup", String.class).invoke(api, name);
            var created = builder.getClass().getMethod("create").invoke(builder);
            grantInWorld(created, "clovercheck.list", player.getWorld().getName());
            grantInWorld(created, "clovercheck.status", player.getWorld().getName() + "_nether");
            user.getClass().getMethod("addGroup", created.getClass()).invoke(user, created);
        } else if (restart && joins == 1) {
            var assigned = group.orElseThrow();
            user.getClass().getMethod("removeGroup", assigned.getClass()).invoke(user, assigned);
        }
        getLogger().info("STACK_PERMISSIONS_PASS round=" + joins + " restart=" + restart + " list=" + granted);
    }

    private static void grantInWorld(Object group, String node, String world) throws ReflectiveOperationException {
        var builder = group.getClass().getMethod("newPermission", String.class).invoke(group, node);
        builder.getClass().getMethod("setWorld", String.class).invoke(builder, world);
        builder.getClass().getMethod("create").invoke(builder);
    }

    // Load WorldEdit through its own plugin loader, as for CloverGraves. No
    // external plugin types are added to the Cardboard runtime or its API.
    private void worldEdit(Player player) throws ReflectiveOperationException {
        var plugin = Bukkit.getPluginManager().getPlugin("WorldEdit");
        require(plugin != null && plugin.isEnabled(), "WorldEdit is disabled");
        var world = player.getWorld();
        int[] columns = {15, 16};
        if (!restart && joins == 1) {
            for (int x : columns) require(world.getBlockAt(x, 120, 8).isEmpty(), "Unexpected test terrain");
            var loader = plugin.getClass().getClassLoader();
            String pkg = "com.sk89q.worldedit.";
            var adapter = loader.loadClass(pkg + "bukkit.BukkitAdapter");
            var target = adapter.getMethod("adapt", org.bukkit.World.class).invoke(null, world);
            var engine = loader.loadClass(pkg + "WorldEdit");
            var instance = engine.getMethod("getInstance").invoke(null);
            var vector = loader.loadClass(pkg + "math.BlockVector3");
            var at = vector.getMethod("at", int.class, int.class, int.class);
            var gold = loader.loadClass(pkg + "world.block.BlockTypes").getField("GOLD_BLOCK").get(null);
            var state = gold.getClass().getMethod("getDefaultState").invoke(gold);
            var edit = loader.loadClass(pkg + "EditSession");
            var set = edit.getMethod("setBlock", vector, loader.loadClass(pkg + "world.block.BlockStateHolder"));
            var session = engine.getMethod("newEditSession", loader.loadClass(pkg + "world.World")).invoke(instance, target);
            try {
                for (int x : columns) {
                    require(Boolean.TRUE.equals(set.invoke(session, at.invoke(null, x, 120, 8), state)),
                            "WorldEdit refused column " + x);
                }
            } finally {
                edit.getMethod("close").invoke(session);
            }
        }
        for (int x : columns) require(world.getBlockAt(x, 120, 8).getType() == Material.GOLD_BLOCK,
                "Missing WorldEdit change at " + x);
        getLogger().info("STACK_WORLDEDIT_PASS round=" + joins + " restart=" + restart + " columns=15,16");
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player p) || !GUEST.equals(p.getUniqueId()) || args.length != 2) return false;
        require(Integer.parseInt(args[1]) == joins && joins == quits + 1, "Unexpected connection order");
        try {
            if (args[0].equals("alive")) {
                require(respawns == joins && deaths == joins && p.getHealth() > 0, "Respawn failed");
                if (clover) grave(p, false);
                else if (restart && joins == 2) check(p, 0, 0, 0);
                else if (!restart && joins == 1) check(p, 0, 2, 3);
                else check(p, 3, 2, 10);
            } else if (args[0].equals("ready")) {
                if (clover && Boolean.getBoolean("cardboard.testCloverServices")) cloverServices(p);
                if (stack.equals("worldedit")) worldEdit(p);
                if (carpet || (!restart && clover && joins == 1)) {
                    die(p);
                    return true;
                }
                if (clover && (!restart || joins == 1)) grave(p, restart);
                else if (!restart && joins == 1) seed(p);
                else check(p, 3, 2, 10);
            } else return false;
            checkDrops(p, 0);
            getLogger().info("STACK_STATE_PASS round=" + joins);
            return true;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot inspect " + stack, failure);
        }
    }
}
