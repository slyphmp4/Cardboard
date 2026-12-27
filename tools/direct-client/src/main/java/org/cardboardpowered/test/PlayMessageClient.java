package org.cardboardpowered.test;

import java.util.Arrays;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/** One server channel is owned by a Bukkit plugin, the other by a typed Fabric receiver. */
final class PlayMessageClient {
    private record Data(Type<Data> type, byte[] bytes) implements CustomPacketPayload {}
    private static final CustomPacketPayload.Type<Data> PLUGIN = channel("bukkit");
    private static final CustomPacketPayload.Type<Data> MOD = channel("fabric");
    private int round, replies;
    private boolean registered, sent, modReply, finished;

    private static CustomPacketPayload.Type<Data> channel(String path) {
        return new CustomPacketPayload.Type<>(Identifier.parse("cardboard_probe:" + path));
    }

    PlayMessageClient() {
        for (var type : java.util.List.of(PLUGIN, MOD)) {
            var codec = CustomPacketPayload.<FriendlyByteBuf, Data>codec(
                    (data, buf) -> buf.writeBytes(data.bytes()), buf -> {
                        byte[] bytes = new byte[buf.readableBytes()];
                        buf.readBytes(bytes);
                        return new Data(type, bytes);
                    });
            PayloadTypeRegistry.clientboundPlay().register(type, codec);
            PayloadTypeRegistry.serverboundPlay().register(type, codec);
        }
    }

    boolean exchange(int visit) {
        if (round != visit) {
            round = visit;
            replies = 0;
            registered = sent = modReply = finished = false;
        }
        if (finished) return true;
        if (!ClientPlayNetworking.canSend(PLUGIN) || !ClientPlayNetworking.canSend(MOD)) return false;
        if (!registered) {
            if (!ClientPlayNetworking.registerReceiver(MOD, (payload, context) -> {
                if (modReply || !Arrays.equals(payload.bytes(), new byte[]{(byte) visit}))
                    throw new AssertionError("Wrong typed Fabric reply");
                modReply = true;
            }) || !ClientPlayNetworking.registerReceiver(PLUGIN, (payload, context) -> {
                var expected = switch (++replies) {
                    case 1 -> new byte[]{42};
                    case 2 -> new byte[]{(byte) visit, 0, (byte) 255};
                    default -> throw new AssertionError("Duplicate Bukkit delivery");
                };
                if (!Arrays.equals(expected, payload.bytes())) throw new AssertionError("Corrupt plugin bytes");
            })) throw new AssertionError("A client receiver survived the disconnect");
            registered = true;
        }
        if (!sent && replies == 1) {
            sent = true;
            ClientPlayNetworking.send(new Data(PLUGIN, new byte[]{(byte) visit, 0, (byte) 255}));
            ClientPlayNetworking.send(new Data(MOD, new byte[]{(byte) visit}));
        }
        if (!modReply || replies != 2) return false;
        if (ClientPlayNetworking.unregisterReceiver(PLUGIN.id()) == null)
            throw new AssertionError("Could not remove plugin receiver");
        System.out.println("DIRECT_PAYLOAD_CLIENT_PASS round=" + visit);
        return finished = true;
    }
}
