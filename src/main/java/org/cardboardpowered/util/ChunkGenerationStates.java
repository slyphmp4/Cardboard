package org.cardboardpowered.util;

import io.papermc.paper.world.chunk.ChunkGenerationState;
import java.util.Optional;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;

public final class ChunkGenerationStates {
    private ChunkGenerationStates() {}

    private static boolean fullStatus(CompoundTag tag) {
        // 26.4 writes lowercase status. Older chunks are inspected before DataFixer runs.
        if (tag.contains("status")) return SerializableChunkData.getChunkStatusFromTag(tag) == ChunkStatus.FULL;
        return tag.read("Status", ChunkStatus.CODEC).orElse(ChunkStatus.EMPTY) == ChunkStatus.FULL;
    }

    public static boolean isFull(Optional<CompoundTag> saved) {
        // The legacy boolean API still considers old FULL chunks generated;
        // the newer state API reports OUTDATED independently of that status.
        return saved.map(ChunkGenerationStates::fullStatus).orElse(false);
    }

    public static ChunkGenerationState fromSaved(Optional<CompoundTag> saved, int currentVersion) {
        if (saved.isEmpty()) return ChunkGenerationState.NOT_GENERATED;
        CompoundTag tag = saved.get();
        int version = tag.getIntOr("DataVersion", -1);
        if (version > currentVersion) throw new IllegalArgumentException("Chunk was saved by a newer Minecraft version: " + version);
        if (version < currentVersion || tag.contains("below_zero_retrogen")) return ChunkGenerationState.OUTDATED;
        return fullStatus(tag)
                ? ChunkGenerationState.GENERATED : ChunkGenerationState.PARTIAL;
    }
}
