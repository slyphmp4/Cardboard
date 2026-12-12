package org.cardboardpowered.mixin.core.dispenser;

import net.minecraft.core.dispenser.BlockSource;
import org.bukkit.util.Vector;
import org.cardboardpowered.bridge.DispenseSourceBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(BlockSource.class)
public abstract class BlockSourceMixin implements DispenseSourceBridge {
    @Unique private Vector cardboard$velocity;
    @Override public Vector cardboard$velocity() { return this.cardboard$velocity; }
    @Override public void cardboard$setVelocity(Vector override) { this.cardboard$velocity = override; }
}
