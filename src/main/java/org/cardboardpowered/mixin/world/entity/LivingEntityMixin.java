package org.cardboardpowered.mixin.world.entity;

import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import org.bukkit.craftbukkit.potion.CraftPotionUtil;
import org.bukkit.craftbukkit.damage.CraftDamageSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.cardboardpowered.bridge.world.entity.LivingEntityBridge;
import org.bukkit.Bukkit;
import org.bukkit.craftbukkit.attribute.CraftAttributeMap;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;

@Mixin(LivingEntity.class)
@SuppressWarnings({"deprecation", "removal"})
public abstract class LivingEntityMixin extends EntityMixin implements LivingEntityBridge {

    @Override
    @org.spongepowered.asm.mixin.gen.Accessor("damageCooldownTime")
    public abstract int cardboard$getDamageCooldownTime();

    @Override
    @org.spongepowered.asm.mixin.gen.Accessor("damageCooldownTime")
    public abstract void cardboard$setDamageCooldownTime(int ticks);

    private transient EntityPotionEffectEvent.Cause bukkitCause;
    private boolean cardboard$bukkitPickUpLoot = true;

    private LivingEntity get() {
        return (LivingEntity)(Object)this;
    }

    @Shadow
    private AttributeMap attributes;

    @org.spongepowered.asm.mixin.Unique private boolean cardboard$drinkingPotion;

    @Override @org.spongepowered.asm.mixin.gen.Invoker("completeUsingItem")
    public abstract void cardboard$completeUsingItem();

    @Override @org.spongepowered.asm.mixin.gen.Accessor("useItemRemaining")
    public abstract void cardboard$setUseItemRemaining(int ticks);
    // private CardboardAttributable craftAttributes;
    private CraftAttributeMap craftAttributes;

    @Override
    public CraftAttributeMap cardboard_getAttr() {
        if (null == craftAttributes) {

            this.craftAttributes = new CraftAttributeMap( get().getAttributes() ); // new CardboardAttributable(this.attributes);
        }
        return craftAttributes;
    }

    @Override
    public boolean cardboard$getBukkitPickUpLoot() {
        return this.cardboard$bukkitPickUpLoot;
    }

    @Override
    public void cardboard$setBukkitPickUpLoot(boolean pickup) {
        this.cardboard$bukkitPickUpLoot = pickup;
    }

    // A projectile and its shooter must remain distinguishable in the damage source.
    @WrapMethod(method = "hurtServer")
    private boolean cardboard$entityDamageEvent(ServerLevel level, DamageSource source, float amount,
                                                 Operation<Boolean> original) {
        var victim = this.getBukkitEntity();
        var direct = source.getDirectEntity();
        var damager = direct != null ? direct : source.getEntity();
        EntityDamageEvent.DamageCause cause;
        if (source.is(DamageTypes.FELL_OUT_OF_WORLD)) {
            cause = EntityDamageEvent.DamageCause.VOID;
        } else if (source.is(DamageTypes.FREEZE)) {
            cause = EntityDamageEvent.DamageCause.FREEZE;
        } else if (direct instanceof Projectile) {
            cause = EntityDamageEvent.DamageCause.PROJECTILE;
        } else if (source.getEntity() != null) {
            cause = EntityDamageEvent.DamageCause.ENTITY_ATTACK;
        } else {
            cause = EntityDamageEvent.DamageCause.CUSTOM;
        }

        var bukkitSource = new CraftDamageSource(source);
        var event = damager == null
                ? new EntityDamageEvent(victim, cause, bukkitSource, amount)
                : new EntityDamageByEntityEvent(((EntityBridge) damager).getBukkitEntity(), victim, cause, bukkitSource, amount);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return false;
        // Death listeners execute inside hurtServer. Restore the last accepted
        // cause when vanilla or another mod rejects the hit.
        var previous = victim.getLastDamageCause();
        victim.setLastDamageCause(event);
        boolean accepted = false;
        try {
            accepted = original.call(level, source, (float) event.getDamage());
            return accepted;
        } finally {
            if (!accepted && victim.getLastDamageCause() == event) victim.setLastDamageCause(previous);
        }
    }

    @Inject(method = "stopFallFlying", at = @At("HEAD"), cancellable = true)
    private void cardboard$toggleGlideStop(CallbackInfo ci) {
        if (!this.get().isFallFlying()) {
            return;
        }

        EntityToggleGlideEvent event = new EntityToggleGlideEvent(
                (org.bukkit.entity.LivingEntity) this.getBukkitEntity(),
                false
        );
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            ci.cancel();
        }
    }

    @Inject(method = "completeUsingItem", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private void cardboard$beforeConsumption(CallbackInfo ci, @Share("cardboardConsume") LocalRef<PlayerItemConsumeEvent> state) {
        if (!(this.get() instanceof ServerPlayer player)) return;
        var bukkit = (CraftPlayer) this.getBukkitEntity();
        var event = new PlayerItemConsumeEvent(bukkit, CraftItemStack.asBukkitCopy(player.getUseItem()),
                org.bukkit.craftbukkit.CraftEquipmentSlot.getHand(player.getUsedItemHand()));
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            player.stopUsingItem();
            bukkit.updateInventory();
            bukkit.updateScaledHealth();
            ci.cancel();
            return;
        }
        state.set(event);
    }

    @WrapOperation(method = "completeUsingItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack cardboard$finishConsumption(ItemStack stack, Level level, LivingEntity user, Operation<ItemStack> original,
            @Share("cardboardConsume") LocalRef<PlayerItemConsumeEvent> state) {
        var event = state.get();
        if (event != null && !CraftItemStack.asBukkitCopy(stack).equals(event.getItem())) {
            stack = CraftItemStack.asNMSCopy(event.getItem());
        }
        boolean previous = this.cardboard$drinkingPotion;
        this.cardboard$drinkingPotion = stack.is(net.minecraft.world.item.Items.POTION);
        try {
            var result = original.call(stack, level, user);
            return event != null && event.getReplacement() != null ? CraftItemStack.asNMSCopy(event.getReplacement()) : result;
        } finally {
            this.cardboard$drinkingPotion = previous;
        }
    }

    @Shadow
    public void dropEquipment( ServerLevel world) {
    	// Shadowed
    }

    @Inject(at = @At("HEAD"), method = "dropAllDeathLoot", cancellable = true)
    public void cardboard_doDrop(ServerLevel world, DamageSource damagesource, CallbackInfo ci) {
        Entity entity = damagesource.getEntity();

        boolean flag = get().lastHurtByPlayerMemoryTime > 0;
        this.dropEquipment(world);
        // Ask the entity itself: LivingEntity's own answer excludes babies, but Monster overrides
        // that away, so inlining the base check silently drops all loot from every baby hostile.
        if (this.shouldDropLoot(world)) {
            this.dropFromLootTable(world, damagesource, flag);
            this.dropCustomDeathLoot((ServerLevel) world, damagesource, flag);
        }

        CraftEventFactory.callEntityDeathEvent(get(), damagesource, ((EntityBridge)this).cardboard_getDrops());
        ((EntityBridge)this).cardboard_setDrops(new ArrayList<>());
        this.dropExperience(world, damagesource.getEntity());
        ci.cancel();
        return;
    }

    /*@Shadow
    public int getXpToDrop(PlayerEntity entityhuman) {
        return 0;
    }*/

    
    // TODO: getExperienceToDrop
    
    @Shadow
    public int getBaseExperienceReward(ServerLevel world) {
    	return 0; // Shadowed
    }
    
    @Shadow
    public boolean isAlwaysExperienceDropper() {
    	return true; // Shadowed
    }
    
    @Override
    public int getExpReward() {
    	Level w = this.mc_world();
    	
    	if (w instanceof ServerLevel) {
    		ServerLevel sw = (ServerLevel) w;
            if ((this.isAlwaysExperienceDropper() || get().lastDamageStamp > 0 && this.isAlwaysExperienceDropper() && sw.getGameRules().get(GameRules.MOB_DROPS))) {
                //int i = getXpToDrop(get().attackingPlayer);
            	int i = getBaseExperienceReward(sw);
            	return i;
            }
    	}
        
        return 0;
    }

    @WrapOperation(method = "aiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;setTicksFrozen(I)V"))
    private void cardboard$naturalThaw(LivingEntity entity, int ticks, Operation<Void> original) {
        if (!this.cardboard$isFreezeLocked()) original.call(entity, ticks);
    }

    // Consume the caller's cause before any plugin callbacks. Nested changes
    // must not inherit the cause of the outer event.
    @WrapMethod(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z")
    private boolean cardboard$effectAdded(MobEffectInstance effect, @Nullable Entity source, Operation<Boolean> original) {
        var cause = this.bukkitCause;
        this.bukkitCause = null;
        var self = this.get();
        if (!(self.level() instanceof ServerLevel level) || !level.getServer().isSameThread() || !this.isValidBF()) {
            return original.call(effect, source);
        }
        if (!self.canBeAffected(effect)) return false;
        if (cause == null) {
            if (source == null && this.cardboard$drinkingPotion) {
                cause = EntityPotionEffectEvent.Cause.POTION_DRINK;
            } else if (source instanceof net.minecraft.world.entity.monster.zombie.Frostbite) {
                cause = EntityPotionEffectEvent.Cause.ATTACK;
            } else if (source instanceof net.minecraft.world.entity.projectile.arrow.AbstractArrow) {
                cause = EntityPotionEffectEvent.Cause.ARROW;
            } else {
                cause = EntityPotionEffectEvent.Cause.UNKNOWN;
            }
        }
        var previous = self.getEffect(effect.getEffect());
        boolean override = previous != null && new MobEffectInstance(previous).update(effect);
        var event = new EntityPotionEffectEvent(
                (org.bukkit.entity.LivingEntity) this.getBukkitEntity(),
                previous == null ? null : CraftPotionUtil.toBukkit(previous), CraftPotionUtil.toBukkit(effect),
                source == null ? null : ((EntityBridge) source).getBukkitEntity(), cause,
                previous == null ? EntityPotionEffectEvent.Action.ADDED : EntityPotionEffectEvent.Action.CHANGED, override);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled() || (override && !event.isOverride())) return false;
        return original.call(effect, source);
    }

    @WrapMethod(method = "removeEffect(Lnet/minecraft/core/Holder;)Z")
    private boolean cardboard$effectRemoved(Holder<MobEffect> type, Operation<Boolean> original) {
        var cause = this.bukkitCause;
        this.bukkitCause = null;
        var self = this.get();
        if (self.level() instanceof ServerLevel level && level.getServer().isSameThread() && this.isValidBF()) {
            var previous = self.getEffect(type);
            if (previous != null) {
                var event = new EntityPotionEffectEvent(
                        (org.bukkit.entity.LivingEntity) this.getBukkitEntity(), CraftPotionUtil.toBukkit(previous), null, null,
                        cause == null ? EntityPotionEffectEvent.Cause.UNKNOWN : cause, EntityPotionEffectEvent.Action.REMOVED, false);
                Bukkit.getPluginManager().callEvent(event);
                if (event.isCancelled()) return false;
            }
        }
        return original.call(type);
    }

    @Override
    public void pushEffectCause(EntityPotionEffectEvent.Cause cause) {
        bukkitCause = cause;
    }

    @Shadow
    protected abstract boolean shouldDropLoot(ServerLevel world);

    @Shadow
    public void dropFromLootTable(ServerLevel world, DamageSource damagesource, boolean flag) {
    }

    //@Shadow
    //public void dropEquipment(DamageSource damagesource, int i, boolean flag) {
    //}
    
    @Shadow
    public void dropCustomDeathLoot( ServerLevel world, DamageSource source, boolean causedByPlayer) {
    }
    
    @Shadow
    public void dropExperience( ServerLevel world, Entity attacker) {}// dropXp( Entity attacker) {}

	@Shadow public abstract HumanoidArm getMainArm();

    @Shadow
    @Nullable
    protected abstract ItemEntity createItemStackToDrop(ItemStack itemStack, boolean bl, boolean bl2);

    @Shadow
    public abstract boolean swing(InteractionHand interactionHand, net.minecraft.world.item.component.SwingAnimation animation, boolean reset);

    @Shadow
    public ItemStack useItem;

    @Shadow
    public abstract void stopUsingItem();

    @Shadow
    public abstract float getYHeadRot();

    /**
     * @reason Bukkit RegainHealthEvent
     */
    @Inject(at = @At("HEAD"), method = "heal(F)V", cancellable = true)
    public void doRegainHealthEvent(float f, CallbackInfo ci) {
        if (this.level().isClientSide()) {
            return;
        }
        heal(f, EntityRegainHealthEvent.RegainReason.CUSTOM);
        ci.cancel();
        return;
    }

    public void heal(float f, EntityRegainHealthEvent.RegainReason regainReason) {
        if (this.level().isClientSide()) {
            // The vanilla injection above lets client-side healing run without Bukkit.
            get().heal(f);
            return;
        }
        if (get().getHealth() > 0.0F) {
            EntityRegainHealthEvent event = new EntityRegainHealthEvent(this.getBukkitEntity(), f, regainReason);
            if (this.isValidBF()) {
                Bukkit.getPluginManager().callEvent(event);
                if (!event.isCancelled()) get().setHealth((float) (get().getHealth() + event.getAmount()));
            }
        }
    }

    @Inject(method = "drop", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
            cancellable = true)
    private void cardboard$playerDropItemEvent(ItemStack stack, boolean thrownFromHand,
            net.minecraft.util.Prediction prediction, CallbackInfoReturnable<ItemEntity> cir,
            @Local ItemEntity itemEntity) {
        if (get() instanceof ServerPlayer && !this.cardboard$allowPlayerDrop(itemEntity, thrownFromHand)) {
            cir.setReturnValue(null);
        }
    }

    private boolean cardboard$allowPlayerDrop(ItemEntity itemEntity, boolean thrownFromHand) {
        if (!(this.getBukkitEntity() instanceof Player player)) {
            return true;
        }
        org.bukkit.entity.Item drop = (org.bukkit.entity.Item) ((EntityBridge) itemEntity).getBukkitEntity();
        org.bukkit.event.player.PlayerDropItemEvent event = new org.bukkit.event.player.PlayerDropItemEvent(player, drop);
        CraftServer.INSTANCE.getPluginManager().callEvent(event);
        if (!event.isCancelled()) {
            return true;
        }
        org.bukkit.inventory.ItemStack inHandItem = player.getInventory().getItemInMainHand();
        if (thrownFromHand && inHandItem.getAmount() == 0) {
            player.getInventory().setItemInMainHand(drop.getItemStack());
        } else if (thrownFromHand && inHandItem.isSimilar(drop.getItemStack())
                && inHandItem.getAmount() < inHandItem.getMaxStackSize() && drop.getItemStack().getAmount() == 1) {
            inHandItem.setAmount(inHandItem.getAmount() + 1);
            player.getInventory().setItemInMainHand(inHandItem);
        } else {
            player.getInventory().addItem(drop.getItemStack());
        }
        return false;
    }

    // Paper start - Extend dropItem API
    @Override
    public final @Nullable ItemEntity cardboard$drop(ItemStack stack, boolean randomizeMotion, boolean includeThrower) {
        return this.cardboard$drop(stack, randomizeMotion, includeThrower, true, null);
    }

    @Override
    public @Nullable ItemEntity cardboard$drop(ItemStack stack, boolean randomizeMotion, boolean includeThrower, boolean callEvent, java.util.function.@Nullable Consumer<org.bukkit.entity.Item> entityOperation) {
        // Paper end - Extend dropItem API
        if (stack.isEmpty()) {
            return null;
        } else if (this.level().isClientSide()) {
            this.swing(InteractionHand.MAIN_HAND, get().getItemInHand(InteractionHand.MAIN_HAND).getOrDefault(
                    net.minecraft.core.component.DataComponents.ATTACK_ANIMATION,
                    net.minecraft.world.item.component.SwingAnimation.DEFAULT), true);
            return null;
        } else {
            ItemEntity itemEntity = this.createItemStackToDrop(stack, randomizeMotion, includeThrower);
            if (itemEntity != null) {
                // CraftBukkit start - fire PlayerDropItemEvent
                if (entityOperation != null) entityOperation.accept((org.bukkit.entity.Item)((EntityBridge)itemEntity).getBukkitEntity());
                if (callEvent && !this.cardboard$allowPlayerDrop(itemEntity, includeThrower)) {
                    return null;
                }
                // CraftBukkit end
                this.level().addFreshEntity(itemEntity);
            }

            return itemEntity;
        }
    }

    // CraftBukkit start
    @Override
    public float cardboard$getBukkitYaw() {
        return this.getYHeadRot();
    }
    // CraftBukkit end
}
