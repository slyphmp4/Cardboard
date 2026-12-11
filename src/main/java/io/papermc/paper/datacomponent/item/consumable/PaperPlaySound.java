package io.papermc.paper.datacomponent.item.consumable;

import org.bukkit.craftbukkit.CraftSound;
import org.bukkit.Sound;
import net.minecraft.world.item.consume_effects.PlaySoundConsumeEffect;

public record PaperPlaySound(
    PlaySoundConsumeEffect impl
) implements ConsumeEffect.PlaySound, PaperConsumableEffectImpl<PlaySoundConsumeEffect> {

    @Override
    public Sound sound() {
        return CraftSound.minecraftHolderToBukkit(this.impl.sound());
    }

    @Override
    public PlaySoundConsumeEffect getHandle() {
        return this.impl;
    }
}
