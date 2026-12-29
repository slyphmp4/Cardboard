package org.cardboardpowered.impl;

import static org.junit.jupiter.api.Assertions.*;

import io.papermc.paper.entity.TeleportFlag;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.minecraft.network.protocol.common.custom.PropertyMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.network.ClientDebugInfo;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.util.ApiVersion;
import org.junit.jupiter.api.Test;

class PatchContractsTest {
    @Test
    void apiCeilingMatchesThePatch() {
        assertTrue(ApiVersion.getOrCreateVersion("26.4").isOlderThan(ApiVersion.CURRENT));
        assertSame(ApiVersion.CURRENT, ApiVersion.getOrCreateVersion("26.4.1"));
        assertTrue(ApiVersion.getOrCreateVersion("26.4.2").isNewerThan(ApiVersion.CURRENT));
    }

    @Test
    void relativeFlagsRemainDistinct() {
        for (var flag : TeleportFlag.Relative.values()) {
            assertSame(flag, CraftEntity.deltaRelativeToAPI(CraftEntity.deltaRelativeToNMS(flag)));
        }
    }

    @Test
    void clientPropertiesAreImmutableSnapshots() {
        var info = new ClientDebugInfo();
        assertTrue(ClientModSnapshot.read(null).mods().isEmpty());
        assertTrue(ClientModSnapshot.read(info).mods().isEmpty());
        var mod = Identifier.parse("fixture:example");
        var version = Identifier.parse("fixture:version");
        info.appendModInfo(Map.of(mod, new PropertyMap(Map.of(version, "1.0"))));
        var snapshot = ClientModSnapshot.read(info);
        var entry = snapshot.mod(Key.key("fixture:example"));
        assertNotNull(entry);
        assertEquals("1.0", entry.property(Key.key("fixture:version")).value());
        assertNull(entry.property(Key.key("fixture:absent")));
        assertNull(snapshot.mod(Key.key("fixture:absent")));
        assertThrows(UnsupportedOperationException.class, () -> snapshot.mods().clear());
        assertThrows(UnsupportedOperationException.class, () -> entry.properties().clear());
        info.appendModInfo(Map.of(mod, new PropertyMap(Map.of(Identifier.parse("fixture:name"), "fixture"))));
        assertEquals(1, entry.properties().size());
        assertEquals(2, ClientModSnapshot.read(info).mod(entry.key()).properties().size());
    }
}
