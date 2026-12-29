package org.cardboardpowered.impl;

import io.papermc.paper.connection.PluginMessageBridgeImpl;
import java.util.Objects;
import net.fabricmc.fabric.api.networking.v1.ClientboundPlayChannelEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.impl.networking.PayloadTypeRegistryImpl;
import net.fabricmc.fabric.impl.networking.RegistrationPayload;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.Bukkit;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.StandardMessenger;
import org.cardboardpowered.bridge.network.DiscardedPayloadBridge;
import org.cardboardpowered.bridge.server.network.ServerGamePacketListenerImplBridge;

/** Mirror Fabric's accepted Play registrations into the current Bukkit session. */
public final class FabricPluginChannels {
    private FabricPluginChannels() {}

    public static void initialize() {
        ServerPlayConnectionEvents.JOIN.register((listener, sender, server) -> {
            // Fabric may already have negotiated Play channels in Configuration.
            for (var id : ServerPlayNetworking.getSendable(listener).toArray(Identifier[]::new)) {
                update(listener, id, true);
            }
            bridge(listener).getPlayer().sendSupportedChannels();
        });
        ClientboundPlayChannelEvents.REGISTER.register((listener, sender, server, ids) -> {
            for (var id : ids) update(listener, id, true);
        });
        ClientboundPlayChannelEvents.UNREGISTER.register((listener, sender, server, ids) -> {
            for (var id : ids) update(listener, id, false);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> bridge(listener).cardboard$pluginChannels().clear());
    }

    private static ServerGamePacketListenerImplBridge bridge(ServerGamePacketListenerImpl listener) {
        return (ServerGamePacketListenerImplBridge) listener;
    }

    private static boolean active(ServerGamePacketListenerImpl listener) {
        return listener != null && listener.player.connection == listener && listener.connection.isConnected()
                && listener.connection.getPacketListener() == listener && !bridge(listener).cardboard$isWaitingForConfiguration();
    }

    private static void update(ServerGamePacketListenerImpl listener, Identifier id, boolean register) {
        if (!active(listener) || id.getNamespace().equals("minecraft")
                || PayloadTypeRegistryImpl.CLIENTBOUND_PLAY.get(id) != null) return;
        var channel = id.toString();
        if (channel.length() > Messenger.MAX_CHANNEL_SIZE) return;
        var player = bridge(listener).getPlayer();
        if (!register) {
            player.removeChannel(channel);
        } else if (PluginMessageBridgeImpl.DISABLE_CHANNEL_LIMIT || player.channels().size() < 128) {
            // Large mod packs can have more Fabric channels than Bukkit accepts.
            // Keep the Bukkit cap without changing Fabric's own channel state.
            player.addChannel(channel);
        }
    }

    public static void advertise(ServerGamePacketListenerImpl listener) {
        if (!active(listener)) return;
        var ids = Bukkit.getMessenger().getIncomingChannels().stream()
                .map(Identifier::tryParse).filter(Objects::nonNull)
                .filter(id -> PayloadTypeRegistryImpl.SERVERBOUND_PLAY.get(id) == null)
                .toList();
        if (ids.isEmpty()) return;
        // Fabric owns the minecraft:register codec. A DiscardedPayload with
        // that identifier would be encoded as the wrong Java type.
        listener.send(new ClientboundCustomPayloadPacket(new RegistrationPayload(RegistrationPayload.REGISTER, ids)));
    }

    public static void send(ServerGamePacketListenerImpl listener, String channel, byte[] bytes) {
        if (!active(listener)) return;
        var id = Identifier.parse(channel.equals("BungeeCord") ? "bungeecord:main" : channel);
        String registered = StandardMessenger.validateAndCorrectChannel(id.toString());
        if (bridge(listener).cardboard$pluginChannels().contains(registered)) {
            listener.send(new ClientboundCustomPayloadPacket(DiscardedPayloadBridge.create(id, bytes)));
        }
    }

    public static void receive(ServerGamePacketListenerImpl listener, DiscardedPayload payload) {
        if (!active(listener)) return;
        String channel = payload.id().toString();
        if (channel.length() > Messenger.MAX_CHANNEL_SIZE) return;
        byte[] bytes = ((DiscardedPayloadBridge) (Object) payload).cardboard$data();
        Bukkit.getMessenger().dispatchIncomingMessage(bridge(listener).cardboard$playerGameConnection(), channel, bytes);
    }
}
