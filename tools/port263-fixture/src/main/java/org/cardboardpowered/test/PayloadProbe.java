package org.cardboardpowered.test;

import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.Map;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.common.custom.ModListPayload;
import net.minecraft.network.protocol.common.custom.PropertyMap;
import net.minecraft.resources.Identifier;

/** Runs in the transformed server, against real packet codecs. */
public final class PayloadProbe {
    public static void verify() {
        var channel = Identifier.parse("cardboard_port263_fixture:unregistered");
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var codec = DiscardedPayload.<FriendlyByteBuf>codec(channel, 32767);
            for (int length : new int[]{0, 1, 32767}) {
                byte[] original = new byte[length];
                new java.util.Random(779).nextBytes(original);
                buffer.clear().writeBytes(original);
                var decoded = codec.decode(buffer);
                if (!decoded.id().equals(channel) || buffer.isReadable()) throw new AssertionError("Wrong payload frame");
                buffer.clear();
                codec.encode(buffer, decoded);
                byte[] restored = new byte[buffer.readableBytes()];
                buffer.readBytes(restored);
                if (!Arrays.equals(original, restored)) throw new AssertionError("Unknown payload bytes lost");
                if (length == 32767) {
                    var small = DiscardedPayload.<FriendlyByteBuf>codec(channel, length - 1);
                    buffer.clear();
                    reject(() -> small.encode(buffer, decoded));
                    if (buffer.isReadable()) throw new AssertionError("Oversized write partially committed");
                }
            }
            buffer.clear().writeZero(32768);
            reject(() -> codec.decode(buffer));
            if (buffer.readerIndex() != 0) throw new AssertionError("Oversized frame partially consumed");

            // The new client debug codec must stay on the registered vanilla path.
            var property = Identifier.parse("test:" + "p".repeat(59));
            var id = Identifier.parse("test:" + "m".repeat(251));
            var list = new ModListPayload(Map.of(id, new PropertyMap(Map.of(property, "x".repeat(128)))));
            buffer.clear();
            ModListPayload.STREAM_CODEC.encode(buffer, list);
            if (!list.equals(ModListPayload.STREAM_CODEC.decode(buffer)) || buffer.isReadable()) {
                throw new AssertionError("Mod list limits changed");
            }
        } finally {
            buffer.release();
        }
    }

    private static void reject(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Missing custom payload size limit");
    }
}
