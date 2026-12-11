/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.common.collect.BiMap
 *  com.google.common.collect.HashBiMap
 *  io.papermc.paper.world.damagesource.CombatEntry
 *  io.papermc.paper.world.damagesource.CombatTracker
 *  io.papermc.paper.world.damagesource.FallLocationType
 *  net.kyori.adventure.text.Component
 *  org.bukkit.entity.LivingEntity
 *  org.jspecify.annotations.NullMarked
 *  org.jspecify.annotations.Nullable
 */
package io.papermc.paper.world.damagesource;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import io.papermc.paper.adventure.PaperAdventure;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.minecraft.Optionull;
import net.minecraft.util.Util;
import net.minecraft.world.damagesource.FellFromLocation;
import org.bukkit.entity.LivingEntity;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record PaperCombatTrackerWrapper(net.minecraft.world.damagesource.CombatTracker handle) implements CombatTracker {

    private static final BiMap<FellFromLocation, FallLocationType> FALL_LOCATION_MAPPING = Util.make(() -> {
        HashBiMap<FellFromLocation, FallLocationType> map = HashBiMap.create(8);
        map.put(FellFromLocation.GENERIC, FallLocationType.GENERIC);
        map.put(FellFromLocation.LADDER, FallLocationType.LADDER);
        map.put(FellFromLocation.VINES, FallLocationType.VINES);
        map.put(FellFromLocation.WEEPING_VINES, FallLocationType.WEEPING_VINES);
        map.put(FellFromLocation.TWISTING_VINES, FallLocationType.TWISTING_VINES);
        map.put(FellFromLocation.SCAFFOLDING, FallLocationType.SCAFFOLDING);
        map.put(FellFromLocation.OTHER_CLIMBABLE, FallLocationType.OTHER_CLIMBABLE);
        map.put(FellFromLocation.WATER, FallLocationType.WATER);
        return map;
    });

    public LivingEntity getEntity() {
        return (LivingEntity) ( (EntityBridge) this.handle.mob) .getBukkitEntity();
    }

    public List<CombatEntry> getCombatEntries() {
        ArrayList<CombatEntry> combatEntries = new ArrayList<CombatEntry>(this.handle.entries.size());
        this.handle.entries.forEach(combatEntry -> combatEntries.add(new PaperCombatEntryWrapper((net.minecraft.world.damagesource.CombatEntry)combatEntry)));
        return combatEntries;
    }

    public void setCombatEntries(List<CombatEntry> combatEntries) {
        this.handle.entries.clear();
        combatEntries.forEach(combatEntry -> this.handle.entries.add(((PaperCombatEntryWrapper)combatEntry).handle()));
    }

    public @Nullable CombatEntry computeMostSignificantFall() {
        net.minecraft.world.damagesource.CombatEntry combatEntry = this.handle.getMostSignificantFall();
        return combatEntry == null ? null : new PaperCombatEntryWrapper(combatEntry);
    }

    public boolean isInCombat() {
        return this.handle.inCombat;
    }

    public boolean isTakingDamage() {
        return this.handle.takingDamage;
    }

    public int getCombatDuration() {
        return this.handle.getCombatDuration();
    }

    public void addCombatEntry(CombatEntry combatEntry) {
        net.minecraft.world.damagesource.CombatEntry entry = ((PaperCombatEntryWrapper) combatEntry).handle();
        ((org.cardboardpowered.bridge.world.damagesource.CombatTrackerBridge) (Object) this.handle)
                .cardboard$recordDamageAndCheckCombatState(entry);
    }

    public Component getDeathMessage() {
        return PaperAdventure.asAdventure(this.handle.getDeathMessage());
    }

    public void resetCombatState() {
        ((org.cardboardpowered.bridge.world.damagesource.CombatTrackerBridge) (Object) this.handle)
                .cardboard$resetCombatState();
    }

    public FallLocationType calculateFallLocationType() {
        FellFromLocation fallLocation = FellFromLocation.getCurrentFellFromLocation(this.handle().mob);
        return Optionull.map(fallLocation, PaperCombatTrackerWrapper::minecraftToPaper);
    }

    public static FellFromLocation paperToMinecraft(FallLocationType fallLocationType) {
        FellFromLocation fallLocation = (FellFromLocation)FALL_LOCATION_MAPPING.inverse().get((Object)fallLocationType);
        if (fallLocation == null) {
            throw new IllegalArgumentException("Unknown fall location type: " + fallLocationType.id());
        }
        return fallLocation;
    }

    public static FallLocationType minecraftToPaper(FellFromLocation fallLocation) {
        FallLocationType fallLocationType = (FallLocationType)FALL_LOCATION_MAPPING.get((Object)fallLocation);
        if (fallLocationType == null) {
            throw new IllegalArgumentException("Unknown fall location: " + fallLocation.id());
        }
        return fallLocationType;
    }


    // 26.2: new on CombatTracker
    @Override
    public int getLastDamageTime() {
        return this.handle.mob.tickCount - this.handle.lastDamageTime;
    }

}