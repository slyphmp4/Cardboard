package org.cardboardpowered.test;

import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

/** Only installed in disposable terrain probes. Inspect natural generation before warming any templates. */
final class TerralithProbe {
    // Located independently in all three profiles on seed 263264, before any marker was written.
    private static final ChunkPos LAND = new ChunkPos(0, 0);
    private static final ChunkPos RUINS = new ChunkPos(-25, 29);
    private static final Identifier BIOME = Identifier.parse("terralith:cave/caves");
    private static final Identifier STRUCTURE = Identifier.parse("terralith:rubble_forest");

    static void inspect(ServerLevel level) {
        if (level.getSeed() != 263264L) throw new AssertionError("Wrong terrain fixture seed");
        var source = level.getChunkSource();
        var server = level.getServer();
        // This probe runs on an empty server. Keep both chunks loaded through inspection,
        // without blocking the server thread on a synchronous locate or chunk request.
        CompletableFuture.allOf(source.addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, LAND, 0),
                                source.addTicketAndLoadWithRadius(TicketType.PLAYER_LOADING, RUINS, 0))
            .orTimeout(45, TimeUnit.SECONDS).thenComposeAsync(ignored -> verify(level), server)
            .whenCompleteAsync((result, failure) -> {
                source.removeTicketWithRadius(TicketType.PLAYER_LOADING, LAND, 0);
                source.removeTicketWithRadius(TicketType.PLAYER_LOADING, RUINS, 0);
                if (failure != null) {
                    failure.printStackTrace();
                    System.err.println("TERRALITH_PROBE_FAIL world or template verification");
                } else {
                    System.out.println("TERRALITH_PROBE_PASS " + result);
                }
            }, server);
    }

    private static CompletableFuture<String> verify(ServerLevel level) {
        var land = level.getChunkSource().getChunkNow(LAND.x(), LAND.z());
        var chunk = level.getChunkSource().getChunkNow(RUINS.x(), RUINS.z());
        if (land == null || chunk == null) throw new AssertionError("Missing full terrain chunk");
        var biome = land.collectBiomesInPalette(new HashSet<>()).stream()
            .map(b -> b.unwrapKey().orElseThrow().identifier()).filter(BIOME::equals)
            .findFirst().orElseThrow(() -> new AssertionError("Missing Terralith biome in generated chunk"));

        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var start = chunk.getAllStarts().values().stream()
            .filter(s -> STRUCTURE.equals(registry.getKey(s.getStructure())) && s.getPieces().size() == 1
                && RUINS.equals(s.getChunkPos()))
            .findFirst().orElseThrow(() -> new AssertionError("Missing natural forest rubble at " + RUINS));
        var marker = RUINS.getMiddleBlockPosition(300);
        boolean restart = java.nio.file.Files.exists(java.nio.file.Path.of("restore-terralith"));
        if (restart) {
            if (!level.getBlockState(marker).is(Blocks.DIAMOND_BLOCK)) throw new AssertionError("Lost terrain marker");
        } else if (!level.setBlockAndUpdate(marker, Blocks.DIAMOND_BLOCK.defaultBlockState())) {
            throw new AssertionError("Could not place terrain marker");
        }

        // Force conversion of every resource in the pinned mod, including templates
        // that are too rare to appear near this spawn. Exercise the real manager.
        var manager = level.getStructureTemplateManager();
        var ids = manager.listTemplates().filter(id -> "terralith".equals(id.getNamespace())).distinct().sorted().toList();
        if (ids.size() != 366) throw new AssertionError("Unexpected Terralith template count " + ids.size());
        String evidence = "biome=" + biome + " chunk=" + land.getPos()
            + " structure=" + registry.getKey(start.getStructure()) + " start=" + start.getChunkPos()
            + " pieces=" + start.getPieces().size() + " templates=" + ids.size();
        var executor = Util.backgroundExecutor();
        var server = level.getServer();
        int firstTick = server.getTickCount();
        // Let the server tick while workers verify the entire pack. The harness
        // waits for the completion marker before issuing stop on either visit.
        return CompletableFuture.supplyAsync(() -> ids.stream().map(id -> CompletableFuture.runAsync(() -> {
            var template = manager.get(id).orElseThrow(() -> new AssertionError("Missing template " + id));
            if (manager.get(id).orElseThrow() != template) throw new AssertionError("Uncached template " + id);
        }, executor)).toArray(CompletableFuture[]::new), executor).thenCompose(CompletableFuture::allOf)
            .orTimeout(45, TimeUnit.SECONDS).thenApplyAsync(ignored -> {
                int ticks = server.getTickCount() - firstTick;
                if (ticks <= 0) throw new AssertionError("No ticks during template verification");
                System.out.println("TERRALITH_PROBE_TICKS " + ticks);
                return evidence;
            }, server);
    }
}
