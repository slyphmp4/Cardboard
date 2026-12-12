package org.cardboardpowered.mixin.world.level.block;

import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(IceBlock.class)
public interface IceBlockAccessor {
    @Invoker("meltsInto") BlockState cardboard$meltsInto();
}
