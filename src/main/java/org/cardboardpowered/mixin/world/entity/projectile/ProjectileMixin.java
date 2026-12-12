package org.cardboardpowered.mixin.world.entity.projectile;

import org.bukkit.projectiles.ProjectileSource;
import org.cardboardpowered.mixin.world.entity.EntityMixin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.bukkit.craftbukkit.entity.CraftEntity;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.cardboardpowered.bridge.world.entity.EntityBridge;

@Mixin(Projectile.class)
public class ProjectileMixin extends EntityMixin {

    @Inject(at = @At("TAIL"), method = "setOwner")
    public void setProjectileSource(EntityReference<Entity> entity, CallbackInfo ci) {
        // recreateFromPacket sets the owner on client projectiles, which have no Bukkit side
        if (((Projectile)(Object)this).level().isClientSide()) return;
    	cb$refreshProjectileSource(false);
    }

    @org.spongepowered.asm.mixin.Unique private boolean cardboard$cancelledHit;

    @Inject(method = "hitTargetOrDeflectSelf", at = @At("HEAD"), cancellable = true)
    private void cardboard$beforeHit(HitResult result,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<net.minecraft.world.entity.projectile.ProjectileDeflection> cir) {
        Projectile projectile = (Projectile) (Object) this;
        if (projectile.level().isClientSide()) return;
        var event = CraftEventFactory.callProjectileHitEvent(projectile, result);
        this.cardboard$cancelledHit = event != null && event.isCancelled();
        if (this.cardboard$cancelledHit && result.getType() == HitResult.Type.ENTITY) {
            cir.setReturnValue(net.minecraft.world.entity.projectile.ProjectileDeflection.NONE);
        }
    }

    @Shadow
    protected void onHitBlock(BlockHitResult hit) {
        throw new AssertionError("Mixin shadow");
    }

    @Inject(method = "onHitBlock", at = @At("HEAD"), cancellable = true)
    private void cardboard$blockHit(BlockHitResult hit, CallbackInfo ci) {
        if (this.cardboard$cancelledHit) ci.cancel();
    }

    private void cb$refreshProjectileSource(boolean fillCache) {
        CraftEntity craftEntity;
        Entity owner;
        if (fillCache) {
            this.getOwner();
        }
        if ((owner = this.getOwner()) != null && this.projectileSource == null && (craftEntity = ((EntityBridge)owner).getBukkitEntity()) instanceof ProjectileSource) {
            ProjectileSource source = (ProjectileSource)craftEntity;
            this.projectileSource = source;
        }
    }
    
    @Shadow
    public Entity getOwner() {
        return null; // Shadowed
    }

}