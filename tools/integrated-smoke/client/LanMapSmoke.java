package org.cardboardpowered.smoke;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.saveddata.maps.MapId;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.map.MapCanvas;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

/** One server-side map, with a different overlay for each of the two clients. */
final class LanMapSmoke {
    private static byte pixel(boolean guest, int world) {
        return (byte) ((guest ? 64 : 32) + world);
    }

    static int send(int world) {
        var guest = Bukkit.getPlayer(net.minecraft.core.UUIDUtil.createOfflinePlayerUUID("SmokeGuest"));
        var owner = Bukkit.getOnlinePlayers().stream().filter(p -> !p.equals(guest)).findFirst().orElseThrow();
        if (guest == null || !guest.isOnline() || !owner.isOnline()) throw new AssertionError("Missing map viewer");
        var view = Bukkit.createMap(owner.getWorld());
        if (Bukkit.getMap(view.getId()) != view) throw new AssertionError("Lost new MapView identity");
        var overlay = new MapRenderer(true) {
            @Override public void render(MapView map, MapCanvas canvas, Player viewer) {
                canvas.setPixel(11, 12, pixel(guest.equals(viewer), world));
            }
        };
        view.addRenderer(overlay);
        try {
            owner.sendMap(view);
            guest.sendMap(view);
        } finally {
            if (!view.removeRenderer(overlay)) throw new AssertionError("Missing map overlay");
        }
        return view.getId();
    }

    static boolean received(Minecraft client, int id, boolean guest, int world) {
        var map = client.level.getMapData(new MapId(id));
        if (map == null) return false;
        if (map.colors[11 + 12 * 128] != pixel(guest, world)) throw new AssertionError("Wrong per-viewer map color");
        System.out.println("LAN_MAP_PASS guest=" + guest + " world=" + world + " id=" + id);
        return true;
    }
}
