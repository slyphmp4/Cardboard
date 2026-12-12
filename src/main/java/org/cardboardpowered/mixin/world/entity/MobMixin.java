package org.cardboardpowered.mixin.world.entity;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import org.bukkit.event.entity.EntityTransformEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.level.Level;
import org.bukkit.event.entity.EntityTargetEvent;
import org.cardboardpowered.bridge.world.entity.MobBridge;
import org.bukkit.craftbukkit.entity.CraftLivingEntity;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.cardboardpowered.bridge.server.level.ServerLevelBridge;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mob.class)
public abstract class MobMixin extends LivingEntity implements MobBridge, EntityBridge {
    @Shadow
    @Nullable
    public LivingEntity target;

    @Shadow
    protected GoalSelector goalSelector;

    @Shadow
    protected GoalSelector targetSelector;


    @Shadow
    public abstract @Nullable LivingEntity getTargetUnchecked();

    @Shadow
    protected abstract @Nullable LivingEntity asValidTarget(@Nullable LivingEntity target);

    protected MobMixin(EntityType<? extends LivingEntity> entityType, Level level) {
        super(entityType, level);
    }

    @Override
    public GoalSelector cardboard$getGoalSelector() {
        return this.goalSelector;
    }

    @Override
    public GoalSelector cardboard$getTargetSelector() {
        return this.targetSelector;
    }

    @org.spongepowered.asm.mixin.Unique
    private EntityTargetEvent.@Nullable TargetReason cardboard$pendingTargetReason;

    @Override
    public void cardboard$setTargetWithReason(@Nullable LivingEntity target, EntityTargetEvent.TargetReason reason) {
        EntityTargetEvent.TargetReason previous = this.cardboard$pendingTargetReason;
        this.cardboard$pendingTargetReason = reason;
        try {
            ((Mob) (Object) this).setTarget(target);
        } finally {
            this.cardboard$pendingTargetReason = previous;
        }
    }

    // Veto before ConversionType moves equipment, passengers or a leash off the
    // old mob. A cancelled conversion must leave the original intact.
    @Inject(method = "convertTo(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/ConversionParams;Lnet/minecraft/world/entity/EntitySpawnReason;Lnet/minecraft/world/entity/ConversionParams$AfterConversion;)Lnet/minecraft/world/entity/Mob;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ConversionParams;type()Lnet/minecraft/world/entity/ConversionType;", ordinal = 0),
            cancellable = true)
    private void cardboard$winterTransform(CallbackInfoReturnable<Mob> cir, @Local(index = 5) Mob replacement) {
        if (!((Object) this instanceof Zombie zombie) || zombie.level().isClientSide()) return;
        boolean freezing = (zombie.getType() == EntityTypes.ZOMBIE || zombie.getType() == EntityTypes.HUSK)
                && replacement.getType() == EntityTypes.FROSTBITE;
        boolean thawing = zombie.getType() == EntityTypes.FROSTBITE && replacement.getType() == EntityTypes.ZOMBIE;
        if (!freezing && !thawing) return;
        var reason = freezing ? CreatureSpawnEvent.SpawnReason.FROZEN : CreatureSpawnEvent.SpawnReason.DROWNED;
        replacement.setPos(zombie.getX(), zombie.getY(), zombie.getZ());
        var bridge = (EntityBridge) replacement;
        bridge.cardboard$setSpawnReason(reason);
        var target = (org.bukkit.entity.LivingEntity) bridge.getBukkitEntity();
        var transform = new EntityTransformEvent(this.getBukkitEntity(), java.util.List.of(target),
                freezing ? EntityTransformEvent.TransformReason.FROZEN : EntityTransformEvent.TransformReason.DROWNED);
        if (!transform.callEvent() || zombie.isRemoved() || replacement.isRemoved()
                || !new CreatureSpawnEvent(target, reason).callEvent() || zombie.isRemoved() || replacement.isRemoved()) {
            cir.setReturnValue(null);
        }
    }

    @Inject(method = "setTarget(Lnet/minecraft/world/entity/LivingEntity;)V", at = @At("HEAD"), cancellable = true)
    public void setTargetCraftBukkit(LivingEntity livingEntity, CallbackInfo ci) {
        if (this.level().isClientSide()) {
            return;
        }
        EntityTargetEvent.TargetReason reason = this.cardboard$pendingTargetReason;
        this.cardboard$pendingTargetReason = null;
        if (this.getTargetUnchecked() == livingEntity) {
            // Vanilla must still reject a current target that has become invalid.
            return;
        }
        this.cardboard$setTarget(livingEntity, reason == null ? EntityTargetEvent.TargetReason.UNKNOWN : reason);
        // A cancelled Bukkit event must not fall through to vanilla's target assignment.
        ci.cancel();
    }

    @Override
    public boolean cardboard$setTarget(@Nullable LivingEntity target, EntityTargetEvent.@Nullable TargetReason reason) {
        LivingEntity oldTarget = this.getTargetUnchecked();
        if (oldTarget == target) {
            return false;
        }
        if (this.level().isClientSide()) {
            ((Mob) (Object) this).setTarget(target);
            return this.getTargetUnchecked() != oldTarget;
        }
        if (reason != null) {
            if (reason == EntityTargetEvent.TargetReason.UNKNOWN && oldTarget != null && target == null) {
                reason = oldTarget.isAlive() ? EntityTargetEvent.TargetReason.FORGOT_TARGET : EntityTargetEvent.TargetReason.TARGET_DIED;
            }
            if (reason == EntityTargetEvent.TargetReason.UNKNOWN) {
                cardboard$warnUnknownTargetReason(target);
            }
            CraftLivingEntity ctarget = null;
            if (target != null) {
                ctarget = (CraftLivingEntity) target.getBukkitEntity();
            }
            org.bukkit.event.entity.EntityTargetLivingEntityEvent event =
                    new org.bukkit.event.entity.EntityTargetLivingEntityEvent(this.getBukkitEntity(), ctarget, reason);
            if (!event.callEvent()) {
                return false;
            }

            if (event.getTarget() != null) {
                target = ((CraftLivingEntity) event.getTarget()).getHandle();
            } else {
                target = null;
            }
        }
        this.target = this.asValidTarget(target);
        return true;
    }

    @org.spongepowered.asm.mixin.Unique
    private static final java.util.Set<String> cardboard$reportedUnknownTargetSites =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    @org.spongepowered.asm.mixin.Unique
    private void cardboard$warnUnknownTargetReason(@Nullable LivingEntity newTarget) {
        java.util.List<StackWalker.StackFrame> callers = StackWalker.getInstance().walk(frames -> frames
                .dropWhile(frame -> frame.getMethodName().startsWith("cardboard$")
                        || frame.getMethodName().equals("setTargetCraftBukkit")
                        || frame.getMethodName().equals("setTarget"))
                .limit(4)
                .collect(java.util.stream.Collectors.toList()));

        String mobType = EntityType.getKey(this.getType()).toString();
        String callSite = callers.isEmpty() ? "unknown" : callers.get(0).toString();
        if (!cardboard$reportedUnknownTargetSites.add(mobType + '@' + callSite)) {
            return;
        }

        StringBuilder message = new StringBuilder()
                .append("Unknown EntityTargetEvent.TargetReason for ").append(mobType)
                .append(" (uuid=").append(this.getUUID())
                .append(", world=").append(this.level().dimension().identifier())
                .append(", pos=").append(this.blockPosition().toShortString())
                .append("), old target=").append(cardboard$describeTarget(this.getTargetUnchecked()))
                .append(", new target=").append(cardboard$describeTarget(newTarget))
                .append("\n  called from:");
        for (StackWalker.StackFrame frame : callers) {
            message.append("\n    ").append(frame);
        }
        message.append("\n  Only the first occurrence per mob type and call site is logged.")
                .append(" Please report this on the Cardboard issue tracker.");

        ((ServerLevelBridge) this.level()).getCraftServer().getLogger()
                .log(java.util.logging.Level.WARNING, message.toString());
    }

    @org.spongepowered.asm.mixin.Unique
    private static String cardboard$describeTarget(@Nullable LivingEntity entity) {
        return entity == null ? "none" : EntityType.getKey(entity.getType()) + "/" + entity.getUUID();
    }
}
