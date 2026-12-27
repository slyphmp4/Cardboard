package org.cardboardpowered.test;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

record FabricMessageProbe(byte visit) implements CustomPacketPayload {
    private static final Type<FabricMessageProbe> TYPE = new Type<>(Identifier.parse("cardboard_probe:fabric"));
    @Override public Type<FabricMessageProbe> type() { return TYPE; }

    static void register() {
        var codec = CustomPacketPayload.<FriendlyByteBuf, FabricMessageProbe>codec(
                (packet, buf) -> buf.writeByte(packet.visit()), buf -> new FabricMessageProbe(buf.readByte()));
        PayloadTypeRegistry.serverboundPlay().register(TYPE, codec);
        PayloadTypeRegistry.clientboundPlay().register(TYPE, codec);
        ServerPlayNetworking.registerGlobalReceiver(TYPE, (packet, context) -> {
            ServerPlayNetworking.send(context.player(), packet);
            System.out.println("DIRECT_TYPED_PASS round=" + packet.visit());
        });
    }
}
