package org.cardboardpowered.impl;

import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.mods.ClientMod;
import io.papermc.paper.mods.ModList;
import io.papermc.paper.mods.ModProperty;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import net.kyori.adventure.key.Key;
import net.minecraft.server.network.ClientDebugInfo;
import org.jspecify.annotations.Nullable;

/** A read-only view taken after vanilla has validated and accounted for the payloads. */
public final class ClientModSnapshot implements ModList {
    private static final ClientModSnapshot EMPTY = new ClientModSnapshot(Map.of());
    private final Map<Key, ClientMod> index;

    private ClientModSnapshot(Map<Key, ClientMod> index) {
        this.index = Map.copyOf(index);
    }

    public static ModList read(@Nullable ClientDebugInfo info) {
        if (info == null || info.modProperties == null || info.modProperties.isEmpty()) return EMPTY;
        Map<Key, Map<Key, ModProperty>> grouped = new HashMap<>();
        info.modProperties.forEach((id, value) -> {
            Key property = PaperAdventure.asAdventure(id.property());
            grouped.computeIfAbsent(PaperAdventure.asAdventure(id.mod()), ignored -> new HashMap<>())
                    .put(property, new Property(property, value));
        });
        Map<Key, ClientMod> entries = new HashMap<>();
        grouped.forEach((key, properties) -> entries.put(key, new Mod(key, Map.copyOf(properties))));
        return new ClientModSnapshot(entries);
    }

    @Override public Collection<ClientMod> mods() { return index.values(); }
    @Override public @Nullable ClientMod mod(Key key) { return index.get(key); }

    private record Mod(Key key, Map<Key, ModProperty> index) implements ClientMod {
        @Override public Collection<ModProperty> properties() { return index.values(); }
        @Override public @Nullable ModProperty property(Key key) { return index.get(key); }
    }

    private record Property(Key key, String value) implements ModProperty {}
}
