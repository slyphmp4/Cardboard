package org.cardboardpowered.mixin.world.level.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DispenseItemBehavior;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DispenserBlock;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.util.Vector;
import org.cardboardpowered.bridge.world.level.block.DispenserBlockBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(DispenserBlock.class)
public abstract class DispenserBlockMixin implements DispenserBlockBridge {
    @Shadow protected abstract DispenseItemBehavior getDispenseMethod(Level level, ItemStack stack);

    // One Bukkit decision for the entire chain, including modded fallback behaviours.
    @WrapOperation(method = "dispenseFrom", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/dispenser/DispenseItemBehavior;dispense(Lnet/minecraft/core/dispenser/BlockSource;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack cardboard$dispense(DispenseItemBehavior behavior, BlockSource source, ItemStack stack, Operation<ItemStack> original) {
        if (BlockDispenseEvent.getHandlerList().getRegisteredListeners().length == 0) {
            return original.call(behavior, source, stack);
        }
        Direction face = source.state().getValue(DispenserBlock.FACING);
        var item = CraftItemStack.asBukkitCopy(stack.copyWithCount(1));
        var direction = new Vector(face.getStepX(), face.getStepY(), face.getStepZ());
        var event = new BlockDispenseEvent(CraftBlock.at(source.level(), source.pos()), item.clone(), direction.clone());
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return stack;
        var velocity = event.getVelocity();
        if (!velocity.equals(direction)) {
            ((org.cardboardpowered.bridge.DispenseSourceBridge) (Object) source).cardboard$setVelocity(velocity);
        }
        if (item.equals(event.getItem())) return original.call(behavior, source, stack);

        // A plugin supplied the replacement. Do not consume the original slot as well.
        ItemStack replacement = CraftItemStack.asNMSCopy(event.getItem());
        if (!replacement.isEmpty()) {
            original.call(this.getDispenseMethod(source.level(), replacement), source, replacement);
        }
        return stack;
    }
}
