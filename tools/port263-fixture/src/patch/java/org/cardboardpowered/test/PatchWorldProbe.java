package org.cardboardpowered.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/** Same observation code and no Bukkit dependencies on either side of the upgrade. */
public final class PatchWorldProbe implements ModInitializer {
    private static final Path MARKER = Path.of("migration-map-id.txt");
    private static final BlockPos SITE = new BlockPos(390, 70, 390);
    private static final BlockPos FRESH = SITE.offset(1024, 0, 1024);
    private static final int PIXEL = 21 + 17 * 128;
    private static final BlockPos[] COLUMNS = {SITE, FRESH};
    private final java.util.List<BlockPos> tickets = new java.util.ArrayList<>();

    @Override public void onInitialize() {
        if (Files.exists(Path.of("check-terralith"))) {
            ServerLifecycleEvents.SERVER_STARTED.register(server -> TerralithProbe.inspect(server.overworld()));
            return;
        }
        if (Files.exists(Path.of("observe-spawns"))) new SpawnControl().register();
        if (Files.exists(Path.of("measure-ticks"))) {
            new ControlTimings().register();
            return;
        }
        if (Files.exists(Path.of("check-patch"))) {
            // Light propagation is asynchronous. Let the server process the new
            // skylight column before asking whether the roof blocks rain.
            ServerTickEvents.END_SERVER_TICK.register(server -> {
                if (server.getTickCount() == 20) inspectRain(server.overworld());
            });
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try {
                inspect(server.overworld());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
    }

    private void inspect(ServerLevel level) throws IOException {
        boolean create = Files.exists(Path.of("prepare-old-map"));
        if (create) {
            SpawnControl.prepare(level);
            var id = level.getFreeMapId();
            var data = MapItemSavedData.createFresh(0, 0, (byte) 0, true, false, level.dimension());
            data.setColor(21, 17, (byte) 37);
            level.setMapData(id, data);
            Files.writeString(MARKER, Integer.toString(id.id()));
            level.setBlockAndUpdate(SITE.above(3), Blocks.STONE.defaultBlockState());
        }
        int id = Integer.parseInt(Files.readString(MARKER));
        var map = level.getMapData(new MapId(id));
        if (map == null || map.centerX != 0 || map.centerZ != 0 || map.scale != 0
                || map.colors[PIXEL] != 37 || map.locked || !map.dimension.equals(level.dimension())) {
            throw new AssertionError("Lost native map state for " + id);
        }
        if (!level.getBlockState(SITE.above(3)).is(Blocks.STONE)) throw new AssertionError("Missing old roof");
        if (Files.exists(Path.of("check-patch"))) {
            // No players are nearby. A one-off getChunk call does not keep a
            // column available to getHeight or the light engine through tick 20.
            for (var site : COLUMNS) {
                if (level.setChunkForced(site.getX() >> 4, site.getZ() >> 4, true)) tickets.add(site);
                level.getChunkAt(site);
            }
            level.setBlockAndUpdate(FRESH.above(3), Blocks.STONE.defaultBlockState());
        }
        System.out.println("PATCH_MAP_PASS id=" + id + " pixel=" + map.colors[PIXEL]);
    }

    private void inspectRain(ServerLevel level) {
        float saved = level.getRainLevel(1);
        try {
            level.setRainLevel(1);
            for (var site : COLUMNS) {
                if (!level.hasChunk(site.getX() >> 4, site.getZ() >> 4))
                    throw new AssertionError("Weather probe lost its chunk ticket at " + site);
                var open = site.east(3);
                int roof = level.getHeight(Heightmap.Types.MOTION_BLOCKING, site.getX(), site.getZ());
                int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING, open.getX(), open.getZ());
                boolean sky = level.canSeeSky(open), shelteredSky = level.canSeeSky(site);
                boolean rain = level.isRainingAt(open), shelteredRain = level.isRainingAt(site);
                System.out.println("PATCH_WEATHER " + site + " ground=" + ground + " roof=" + roof
                        + " sky=" + sky + "/" + shelteredSky + " rain=" + rain + "/" + shelteredRain);
                if (roof != site.getY() + 4 || ground > open.getY() || !rain || shelteredRain || !sky || shelteredSky) {
                    throw new AssertionError("Precipitation or sky exposure changed at " + site);
                }
            }
        } finally {
            level.setRainLevel(saved);
            for (var site : tickets) level.setChunkForced(site.getX() >> 4, site.getZ() >> 4, false);
            tickets.clear();
        }
        System.out.println("PATCH_RAIN_PASS old=2 new=2");
    }
}
