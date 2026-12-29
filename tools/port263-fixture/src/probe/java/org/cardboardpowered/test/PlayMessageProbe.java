package org.cardboardpowered.test;

import io.papermc.paper.connection.PlayerConnection;
import io.papermc.paper.connection.PlayerGameConnection;
import java.util.Arrays;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

final class PlayMessageProbe implements Listener, PluginMessageListener {
    private static final String CHANNEL = "cardboard_probe:bukkit";
    private final Plugin plugin;
    private int joins, registrations, connections, messages, removals;

    PlayMessageProbe(Plugin plugin) {
        this.plugin = plugin;
        Bukkit.getPluginManager().registerEvents(this, plugin);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, this);
        Bukkit.getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, "cardboard_probe:fabric",
                (channel, player, bytes) -> plugin.getLogger().severe("Fabric packet leaked into Bukkit"));
    }

    private void check(boolean ok) {
        if (!ok || !Bukkit.isPrimaryThread()) throw new AssertionError("Wrong Play message state in round " + joins);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        check(joins == removals && !event.getPlayer().getListeningPluginChannels().contains(CHANNEL));
        joins++;
    }

    @EventHandler public void register(PlayerRegisterChannelEvent event) {
        if (!CHANNEL.equals(event.getChannel())) return;
        var player = event.getPlayer();
        check(++registrations == joins && player.getListeningPluginChannels().contains(CHANNEL));
        byte[] response = {42};
        player.sendPluginMessage(plugin, CHANNEL, response);
        response[0] = 0; // the network must retain an independent copy
    }

    @Override public void onPluginMessageReceived(String channel, PlayerConnection connection, byte[] bytes) {
        check(CHANNEL.equals(channel) && connection instanceof PlayerGameConnection game
                && game.getListeningPluginChannels().contains(CHANNEL) && ++connections == joins);
    }

    @Override public void onPluginMessageReceived(String channel, Player player, byte[] bytes) {
        check(CHANNEL.equals(channel) && ++messages == joins && connections == messages
                && Arrays.equals(bytes, new byte[]{(byte) joins, 0, (byte) 255}));
        player.sendPluginMessage(plugin, channel, bytes);
    }

    @EventHandler public void unregister(PlayerUnregisterChannelEvent event) {
        if (!CHANNEL.equals(event.getChannel())) return;
        check(++removals == joins && messages == joins && !event.getPlayer().getListeningPluginChannels().contains(CHANNEL));
        plugin.getLogger().info("DIRECT_PAYLOAD_SERVER_PASS round=" + joins);
    }
}
