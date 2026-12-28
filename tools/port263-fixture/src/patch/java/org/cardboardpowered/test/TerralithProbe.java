package org.cardboardpowered.test;

import java.util.HashSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.Blocks;

/** Only installed in disposable terrain probes. Inspect natural generation before warming any templates. */
final class TerralithProbe {
    private static boolean terralith(Identifier id) {
        return "terralith".equals(id.getNamespace());
    }

    static void inspect(ServerLevel level) {
        var origin = new BlockPos(0, 80, 0);
        var found = level.findClosestBiome3d(b -> terralith(b.unwrapKey().orElseThrow().identifier()),
            origin, 2048, 32, 32);
        if (found == null) throw new AssertionError("No Terralith biome");
        var land = level.getChunkAt(found.getFirst());
        var biome = land.collectBiomesInPalette(new HashSet<>()).stream()
            .map(b -> b.unwrapKey().orElseThrow().identifier()).filter(TerralithProbe::terralith)
            .sorted().findFirst().orElseThrow(() -> new AssertionError("Missing Terralith biome in generated chunk"));

        var registry = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        var structures = registry.listElements().filter(h -> terralith(h.key().identifier())).toList();
        var pos = level.findNearestMapStructure(HolderSet.direct(structures), origin, 12, false);
        if (pos == null) throw new AssertionError("No naturally generated Terralith structure");
        var chunk = level.getChunkAt(pos);
        var start = chunk.getAllStarts().values().stream()
            .filter(s -> terralith(registry.getKey(s.getStructure())) && !s.getPieces().isEmpty())
            .sorted(java.util.Comparator.comparing(s -> registry.getKey(s.getStructure())))
            .findFirst().orElseThrow(() -> new AssertionError("No Terralith structure pieces at " + pos));
        var marker = new BlockPos(pos.getX(), 300, pos.getZ());
        boolean restart = java.nio.file.Files.exists(java.nio.file.Path.of("restore-terralith"));
        if (restart) {
            if (!level.getBlockState(marker).is(Blocks.DIAMOND_BLOCK)) throw new AssertionError("Lost terrain marker");
        } else if (!level.setBlockAndUpdate(marker, Blocks.DIAMOND_BLOCK.defaultBlockState())) {
            throw new AssertionError("Could not place terrain marker");
        }

        // Force conversion of every resource in the pinned mod, including templates
        // that are too rare to appear near this spawn. Exercise the real manager.
        var manager = level.getStructureTemplateManager();
        var ids = manager.listTemplates().filter(TerralithProbe::terralith).distinct().sorted().toList();
        if (ids.size() != 366) throw new AssertionError("Unexpected Terralith template count " + ids.size());
        String evidence = "biome=" + biome + " chunk=" + land.getPos()
            + " structure=" + registry.getKey(start.getStructure()) + " start=" + start.getChunkPos()
            + " pieces=" + start.getPieces().size() + " templates=" + ids.size();
        var executor = Util.backgroundExecutor();
        var server = level.getServer();
        int firstTick = server.getTickCount();
        // Let the server tick while workers verify the entire pack. The harness
        // waits for the completion marker before issuing stop on either visit.
        CompletableFuture.supplyAsync(() -> ids.stream().map(id -> CompletableFuture.runAsync(() -> {
            var template = manager.get(id).orElseThrow(() -> new AssertionError("Missing template " + id));
            if (manager.get(id).orElseThrow() != template) throw new AssertionError("Uncached template " + id);
        }, executor)).toArray(CompletableFuture[]::new), executor).thenCompose(CompletableFuture::allOf)
            .orTimeout(45, TimeUnit.SECONDS).whenCompleteAsync((ignored, failure) -> {
                if (failure != null) {
                    failure.printStackTrace();
                    System.err.println("TERRALITH_PROBE_FAIL template verification");
                    return;
                }
                int ticks = server.getTickCount() - firstTick;
                if (ticks <= 0) {
                    System.err.println("TERRALITH_PROBE_FAIL no ticks during template verification");
                    return;
                }
                System.out.println("TERRALITH_PROBE_TICKS " + ticks);
                System.out.println("TERRALITH_PROBE_PASS " + evidence);
            }, server);
    }
}
