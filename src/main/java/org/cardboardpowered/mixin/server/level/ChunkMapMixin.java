package org.cardboardpowered.mixin.server.level;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.Shadow;

import org.cardboardpowered.bridge.server.level.ChunkMapBridge;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;

@Mixin(ChunkMap.class)
public class ChunkMapMixin implements ChunkMapBridge {

    @Shadow
    public Long2ObjectLinkedOpenHashMap<ChunkHolder> visibleChunkMap;

    @Shadow
    public Long2ObjectLinkedOpenHashMap<ChunkHolder> updatingChunkMap;

    @Override
    public Long2ObjectLinkedOpenHashMap<ChunkHolder> getChunkHoldersBF() {
        return visibleChunkMap;
    }

    @Override
    public Long2ObjectLinkedOpenHashMap<ChunkHolder> getUpdatingChunkHoldersBF() {
        return updatingChunkMap;
    }

    @Unique private int cardboard$sendLimit = -1;

    @Override public int cardboard$getSendLimit() { return this.cardboard$sendLimit; }

    @Override public void cardboard$setSendLimit(int distance) { this.cardboard$sendLimit = distance; }

    // Only narrow the native radius. Keep both the client's request and the server load limit.
    @ModifyReturnValue(method = "getPlayerViewDistance", at = @At("RETURN"))
    private int cardboard$limitChunkSending(int nativeRadius) {
        return this.cardboard$sendLimit < 0 ? nativeRadius : Math.min(nativeRadius, this.cardboard$sendLimit);
    }
}
