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
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/** Same observation code and no Bukkit dependencies on either side of the upgrade. */
public final class PatchWorldProbe implements ModInitializer {
    private static final Path MARKER = Path.of("migration-map-id.txt");
    private static final BlockPos SITE = new BlockPos(390, 70, 390);
    private static final BlockPos FRESH = SITE.offset(1024, 0, 1024);
    private static final int PIXEL = 21 + 17 * 128;

    @Override public void onInitialize() {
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

    private static void inspect(ServerLevel level) throws IOException {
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
            level.setBlockAndUpdate(FRESH.above(3), Blocks.STONE.defaultBlockState());
        }
        System.out.println("PATCH_MAP_PASS id=" + id + " pixel=" + map.colors[PIXEL]);
    }

    private static void inspectRain(ServerLevel level) {
        float saved = level.getRainLevel(1);
        try {
            level.setRainLevel(1);
            for (var site : new BlockPos[]{SITE, FRESH}) {
                var open = site.east(3);
                if (!level.isRainingAt(open) || level.isRainingAt(site)
                        || !level.canSeeSky(open) || level.canSeeSky(site)) {
                    throw new AssertionError("Precipitation or sky exposure changed at " + site);
                }
            }
        } finally {
            level.setRainLevel(saved);
        }
        System.out.println("PATCH_RAIN_PASS old=2 new=2");
    }
}
