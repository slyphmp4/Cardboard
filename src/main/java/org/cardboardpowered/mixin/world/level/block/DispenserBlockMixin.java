package org.cardboardpowered.mixin.world.level.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.DispenseBehavior;
import net.minecraft.server.level.ServerLevel;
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
    @Shadow protected abstract List<DispenseBehavior> getDispenseMethods(ServerLevel level, ItemStack stack);

    // One Bukkit decision for the entire chain, including modded fallback behaviours.
    @WrapOperation(method = "dispenseFrom", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/core/dispenser/DispenseBehavior;dispense(Ljava/lang/Iterable;Lnet/minecraft/core/dispenser/BlockSource;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack cardboard$dispense(Iterable<DispenseBehavior> chain, BlockSource source, ItemStack stack, Operation<ItemStack> original) {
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
        if (item.equals(event.getItem())) return original.call(chain, source, stack);

        // A plugin supplied the replacement. Do not consume the original slot as well.
        ItemStack replacement = CraftItemStack.asNMSCopy(event.getItem());
        if (!replacement.isEmpty()) {
            original.call(this.getDispenseMethods(source.level(), replacement), source, replacement);
        }
        return stack;
    }
}
