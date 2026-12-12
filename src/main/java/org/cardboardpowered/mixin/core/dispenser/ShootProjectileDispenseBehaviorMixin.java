package org.cardboardpowered.mixin.core.dispenser;

import net.minecraft.world.item.ItemStack;
import net.minecraft.core.dispenser.BlockSource;
import net.minecraft.core.dispenser.ShootProjectileDispenseBehavior;
import org.bukkit.craftbukkit.projectiles.CraftBlockProjectileSource;
import org.cardboardpowered.bridge.DispenseSourceBridge;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(ShootProjectileDispenseBehavior.class)
public abstract class ShootProjectileDispenseBehaviorMixin {
    @ModifyArgs(method = "execute", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/projectile/Projectile;spawnProjectileUsingShoot(Lnet/minecraft/world/entity/projectile/Projectile;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;DDDFF)Lnet/minecraft/world/entity/projectile/Projectile;"))
    private void cardboard$shooter(Args args, BlockSource source, ItemStack stack) {
        ((EntityBridge) args.get(0)).setProjectileSourceBukkit(new CraftBlockProjectileSource(source.blockEntity()));
        var velocity = ((DispenseSourceBridge) (Object) source).cardboard$velocity();
        if (velocity != null) {
            args.set(3, velocity.getX());
            args.set(4, velocity.getY());
            args.set(5, velocity.getZ());
        }
    }
}
