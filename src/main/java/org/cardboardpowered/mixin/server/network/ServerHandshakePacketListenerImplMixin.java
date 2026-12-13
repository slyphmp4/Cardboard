package org.cardboardpowered.mixin.server.network;

import com.google.common.net.InetAddresses;
import com.google.gson.Gson;
import com.mojang.authlib.properties.Property;
import java.net.InetSocketAddress;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.server.network.ServerHandshakePacketListenerImpl;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.cardboardpowered.bridge.network.ConnectionBridge;
import org.cardboardpowered.bridge.server.network.ServerLoginPacketListenerImplBridge;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerHandshakePacketListenerImpl.class)
public abstract class ServerHandshakePacketListenerImplMixin {
    @Unique private static final Gson CARDBOARD_GSON = new Gson();
    @Shadow @Final private Connection connection;

    // Vanilla has already checked the protocol and the transfer policy. A failed
    // handshake never installs a login listener. Keep the host parameters intact.
    @Inject(method = "handleIntention", at = @At("RETURN"))
    private void cardboard$loginHost(ClientIntentionPacket packet, CallbackInfo ci) {
        if (!(this.connection.getPacketListener() instanceof ServerLoginPacketListenerImpl login)) return;
        String host = packet.hostName();
        if (org.spigotmc.SpigotConfig.bungee) {
            // Legacy forwarding must only be enabled on a proxy-only backend.
            try {
                String[] parts = host.split("\0", -1);
                if (parts.length != 3 && parts.length != 4) throw new IllegalArgumentException();
                var address = InetAddresses.forString(parts[1]);
                var uuid = UUID.fromString(parts[2].replaceFirst(
                        "^([0-9a-fA-F]{8})([0-9a-fA-F]{4})([0-9a-fA-F]{4})([0-9a-fA-F]{4})([0-9a-fA-F]{12})$",
                        "$1-$2-$3-$4-$5"));
                Property[] properties = parts.length == 4 ? CARDBOARD_GSON.fromJson(parts[3], Property[].class) : new Property[0];
                if (properties == null || java.util.Arrays.stream(properties).anyMatch(
                        p -> p == null || p.name() == null || p.value() == null)
                        || !(this.connection.getRemoteAddress() instanceof InetSocketAddress remote)) {
                    throw new IllegalArgumentException();
                }
                var bridge = (ConnectionBridge) this.connection;
                bridge.setSpoofedUUID(uuid);
                bridge.setSpoofedProfile(properties);
                this.connection.address = new InetSocketAddress(address, remote.getPort());
                host = parts[0];
            } catch (IllegalArgumentException | com.google.gson.JsonParseException invalid) {
                login.disconnect(Component.literal("This server requires valid proxy forwarding."));
                return;
            }
        }
        ((ServerLoginPacketListenerImplBridge) login).setHostname(host + ":" + packet.port());
    }
}
