package org.cardboardpowered.test;

import com.mojang.brigadier.suggestion.Suggestions;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;

/** Two separate connections by a non-operator. Only the fixture profile loads the content mod. */
public final class DirectClient implements ClientModInitializer {
    private static final String ADDRESS = "127.0.0.1:25589";
    private final String profile = System.getProperty("cardboard.connectionProfile");
    private final boolean fixture = "fixture".equals(profile);
    private final String stack = System.getProperty("cardboard.releaseStack", "");
    private final boolean release = !stack.isEmpty();
    private final boolean initial = "initial".equals(System.getProperty("cardboard.releasePhase"));
    private final boolean walking = initial && "travel".equals(stack);
    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(walking ? 1380 : 180);
    private long walkStart;
    private double startZ;
    private final String expected = fixture ? "ready" : release ? "cbverify" : "help";
    private boolean expectRejection = initial && "velocity".equals(stack);
    private long nextTreeReport;
    private int round = 1;
    private int stage;
    private long next;
    private CompletableFuture<Suggestions> completion;
    private PlayMessageClient messages;

    @Override public void onInitializeClient() {
        var loader = FabricLoader.getInstance();
        if (loader.isModLoaded("cardboard") || loader.isModLoaded("cardboard_port263_fixture") != fixture) {
            throw new IllegalStateException("Client mod set differs from " + profile);
        }
        if (fixture && !release) messages = new PlayMessageClient();
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(Minecraft client) {
        try {
            long now = System.nanoTime();
            if (now > deadline) throw new AssertionError("Timed out in " + profile + " round " + round + " stage " + stage
                    + ", screen=" + (client.gui.screen() == null ? "none" : client.gui.screen().getTitle().getString()));
            if (now < next) return;
            if (stage == 0) {
                if (!client.isGameLoadFinished() || client.gui.overlay() != null) return;
                ConnectScreen.startConnecting(new TitleScreen(), client, ServerAddress.parseString(ADDRESS),
                        new ServerData("Direct server smoke", ADDRESS, ServerData.Type.LAN), false, null);
                stage = expectRejection ? 11 : 1;
                return;
            }
            if (stage == 11) {
                if (client.player != null || client.level != null) throw new AssertionError("Rejected guest entered a world");
                if (!(client.gui.screen() instanceof DisconnectedScreen)) return;
                System.out.println("STACK_REJECTED");
                expectRejection = false;
                next = now + TimeUnit.SECONDS.toNanos(2);
                stage = 0;
                return;
            }
            if (stage == 4) {
                if (client.player != null || client.level != null) return;
                if (++round > 2) {
                    System.out.println("DIRECT_CLIENT_PASS " + profile);
                    stage = 5;
                    client.stop();
                } else {
                    // CloverChat enforces five seconds between guest commands.
                    next = now + TimeUnit.SECONDS.toNanos("clover".equals(stack) ? 6 : 1);
                    stage = 0;
                }
                return;
            }
            if (stage == 5) return;
            if (client.player == null || client.level == null) {
                if (stage != 1) throw new AssertionError("Unexpected disconnect in " + profile);
                return;
            }
            if (client.getSingleplayerServer() != null) throw new AssertionError("Expected a TCP connection");
            var connection = client.player.connection;
            var context = connection.getSuggestionsProvider();
            if (stage == 1 && "travel".equals(stack)) {
                if (client.gui.screen() != null || client.gui.overlay() != null) return;
                if (walkStart == 0) {
                    walkStart = now;
                    startZ = client.player.getZ();
                    System.out.println("DIRECT_JOIN " + profile + " round=" + round + " z=" + startZ);
                }
                long seconds = TimeUnit.NANOSECONDS.toSeconds(now - walkStart);
                if (walking) {
                    // Use normal movement input and let the client send its own packets.
                    client.player.setYRot(0);
                    client.options.keyUp.setDown(seconds < 600);
                    double distance = client.player.getZ() - startZ;
                    if (seconds >= 30 && distance < 2 * seconds) {
                        throw new AssertionError("Guest stopped moving after " + seconds + "s at " + distance);
                    }
                    if (seconds < 600) return;
                    System.out.println("TRAVEL_CLIENT_PASS seconds=" + seconds + " blocks=" + distance);
                } else if (seconds < 5) return;
                walkStart = 0;
                stage = 3;
                return;
            }
            if (stage == 1 && stack.startsWith("observe-")) {
                int center = (round == 1 ? 128 : 256) * 16 + 8;
                if (Math.abs(client.player.getX() - center) > 2 || Math.abs(client.player.getZ() - center) > 2) return;
                System.out.println("DIRECT_JOIN " + profile + " round=" + round + " site=" + center);
                stage = 12;
                next = now + TimeUnit.SECONDS.toNanos(25);
                return;
            }
            if (stage == 12) {
                if (stack.equals("observe-cardboard")) {
                    int id = Integer.parseInt(System.getProperty("cardboard.releasePhase"));
                    var map = client.level.getMapData(new net.minecraft.world.level.saveddata.maps.MapId(id));
                    if (map == null || map.colors[21 + 17 * 128] != 37 || map.colors[11 + 12 * 128] != 68)
                        throw new AssertionError("Client lost the migrated map or the Bukkit renderer pixel");
                    System.out.println("MIGRATED_MAP_CLIENT_PASS id=" + id + " round=" + round);
                }
                stage = 3;
            }
            if (stage == 1) {
                if (messages != null && !messages.exchange(round)) return;
                var root = connection.commandSuggestions().parse("", context).parseResults().getContext().getRootNode();
                if (now >= nextTreeReport) {
                    System.out.println("DIRECT_TREE " + root.getChildren().stream().map(node -> node.getName()).sorted().toList());
                    nextTreeReport = now + TimeUnit.SECONDS.toNanos(10);
                }
                if (root.getChild(fixture ? "cbjoinprobe" : expected) == null) return;
                if ("clover".equals(stack)) {
                    var info = connection.getPlayerInfo(client.player.getUUID());
                    var team = client.level.getScoreboard().getPlayersTeam("DirectGuest");
                    if (info == null || team == null) return;
                    if (!"DirectGuest".equals(info.getProfile().name()) || !team.getPlayers().contains("DirectGuest"))
                        throw new AssertionError("Wrong TAB profile or scoreboard team");
                    System.out.println("STACK_TAB_CLIENT_PASS round=" + round + " team=" + team.getName());
                }
                if (root.getChild("op") != null || root.getChild("stop") != null || root.getChild("port263audit") != null
                        || root.getChild("cbpermprobe") != null)
                    throw new AssertionError("Operator command exposed to guest");
                if (fixture && BuiltInRegistries.ITEM.get(Identifier.parse("cardboard_port263_fixture:probe")).isEmpty())
                    throw new AssertionError("Test mod item not registered on client");
                completion = connection.commandSuggestions().parse(fixture ? "cbjoinprobe re" : release ? "cbver" : "he", context).computeSuggestions();
                stage = 2;
            } else if (stage == 2 && completion.isDone()) {
                var suggestions = completion.join().getList();
                if (suggestions.stream().noneMatch(entry -> entry.getText().equals(expected)))
                    throw new AssertionError("Missing completion " + expected + " in " + suggestions);
                if (fixture) connection.sendCommand("cbpermprobe denied " + round);
                if ("clover".equals(stack)) connection.sendChat("ReleaseGuest" + round);
                connection.sendCommand(fixture ? "cbjoinprobe ready " + round : release ? "cbverify ready " + round : "help");
                System.out.println("DIRECT_JOIN " + profile + " round=" + round + " tab=" + expected);
                if (fixture) {
                    stage = 6;
                } else if ("carpet".equals(stack) || (initial && "clover".equals(stack) && round == 1)) {
                    stage = 8;
                } else {
                    next = now + TimeUnit.SECONDS.toNanos(2);
                    stage = 3;
                }
            } else if (stage == 6 || stage == 7) {
                var root = connection.commandSuggestions().parse("", context).parseResults().getContext().getRootNode();
                if (root.getChild("cbjoinprobe") == null || root.getChild("port263audit") != null)
                    throw new AssertionError("Wrong command tree after permission change");
                boolean visible = root.getChild("cbpermprobe") != null;
                if (stage == 6 && visible) {
                    connection.sendCommand("cbpermprobe allowed " + round);
                    stage = 7;
                } else if (stage == 7 && !visible) {
                    System.out.println("DIRECT_PERMISSION_PASS round=" + round);
                    if (round == 2) {
                        // Only the server closes this session. A lost kick will time out.
                        connection.sendCommand("cbjoinprobe kick");
                        stage = 4;
                    } else {
                        next = now + TimeUnit.SECONDS.toNanos(1);
                        stage = 3;
                    }
                }
            } else if (stage == 8 && client.player.isDeadOrDying()) {
                next = now + TimeUnit.SECONDS.toNanos(1);
                stage = 9;
            } else if (stage == 9) {
                client.player.respawn();
                next = now + TimeUnit.SECONDS.toNanos("clover".equals(stack) ? 6 : 2);
                stage = 10;
            } else if (stage == 10) {
                if (client.player.isDeadOrDying()) throw new AssertionError("Still dead after respawn");
                connection.sendCommand("cbverify alive " + round);
                next = now + TimeUnit.SECONDS.toNanos(1);
                stage = 3;
            } else if (stage == 3) {
                // Leaving the world alone can leave a live TCP channel on the proxy.
                connection.getConnection().disconnect(Component.literal("Test client leaving"));
                client.disconnect(new TitleScreen(), false);
                stage = 4;
            }
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }
}
