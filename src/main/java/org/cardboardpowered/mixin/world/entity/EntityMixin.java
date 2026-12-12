/**
 * Cardboard - Spigot/Paper for Fabric
 * 
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU General Public License
 * as published by the Free Software Foundation; either version 3
 * of the License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 */
package org.cardboardpowered.mixin.world.entity;

import org.cardboardpowered.bridge.commands.CommandSourceBridge;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
// import com.llamalad7.mixinextras.sugar.Local;

import me.isaiah.common.entity.IRemoveReason;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.entity.*;
import org.bukkit.entity.Pose;
import org.bukkit.event.entity.EntityAirChangeEvent;
import org.bukkit.event.entity.EntityCombustByBlockEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDropItemEvent;
import org.bukkit.event.entity.EntityPoseChangeEvent;
import org.bukkit.projectiles.ProjectileSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;

@Mixin(Entity.class)
public abstract class EntityMixin implements CommandSourceBridge, EntityBridge {

    public CraftEntity bukkitEntity;
    public org.bukkit.projectiles.ProjectileSource projectileSource;
    private ArrayList<org.bukkit.inventory.ItemStack> drops = new ArrayList<org.bukkit.inventory.ItemStack>();
    private boolean forceDrops;
    private org.bukkit.event.entity.EntityRemoveEvent.Cause cardboard$removeEventCause;
    private boolean cardboard$generation;
    private boolean cardboard$fixedPose;

    @Override
    public ArrayList<org.bukkit.inventory.ItemStack> cardboard_getDrops() {
        return drops;
    }

    @Override
    public void cardboard_setDrops(ArrayList<org.bukkit.inventory.ItemStack> drops) {
        this.drops = drops;
    }
    
    @Override
    public AABB cardboad_getBoundingBoxAt(double x2, double y2, double z2) {
        return this.dimensions.makeBoundingBox(x2, y2, z2);
    }

    @Override
    public boolean cardboard_getForceDrops() {return forceDrops;}

    @Override
    public void cardboard_setForceDrops(boolean forceDrops) {
        this.forceDrops = forceDrops;
    }

    @Override
    public org.bukkit.event.entity.EntityRemoveEvent.Cause cardboard$getRemoveEventCause() {
        return this.cardboard$removeEventCause;
    }

    @Override
    public void cardboard$setRemoveEventCause(org.bukkit.event.entity.EntityRemoveEvent.Cause cause) {
        this.cardboard$removeEventCause = cause;
    }

    @Override
    public boolean cardboard$isGeneration() {
        return this.cardboard$generation;
    }

    @Override
    public void cardboard$setGeneration(boolean generation) {
        this.cardboard$generation = generation;
    }

    @Override
    public boolean cardboard$hasFixedPose() {
        return this.cardboard$fixedPose;
    }

    @Override
    public void cardboard$setFixedPose(boolean fixed) {
        this.cardboard$fixedPose = fixed;
    }

    @Shadow
    private Level level;
    
    @Override
    public Level mc_world() {
    	return level;
    }

    @Shadow
    private EntityDimensions dimensions;

    @Shadow
    private Entity.RemovalReason removalReason;

    public EntityMixin() {
    }

    /*
    public void sendSystemMessage(Text message) {
        // TODO: 1.19
    	
    	((Entity) (Object) this).sendMessage(message);
    	//((Entity) (Object) this).sendSystemMessage(message, UUID.randomUUID());
    }
    */

    public boolean valid = false;
    public boolean cardboard$inWorld = false;
    public Location origin_bukkit;

    @Override
    public Location getOriginBF() {
        return origin_bukkit;
    }

    @Override
    public void setOriginBF(Location loc) {
        this.origin_bukkit = loc;
    }

    @Override
    public boolean isValidBF() {
        return valid;
    }

    @Override
    public void setValid(boolean b) {
        this.valid = b;
    }

    @Redirect(at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"),
    		method = "spawnAtLocation(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/entity/item/ItemEntity;")
    		// method = "dropStack(Lnet/minecraft/server/world/ServerWorld;Lnet/minecraft/item/ItemStack;F)Lnet/minecraft/entity/ItemEntity;")
    public boolean cardboard$mixinEntity_dropStack_EntityDropItemEvent(ServerLevel world, Entity entity, ServerLevel sworld, ItemStack itemstack, Vec3 offset) {
        if (itemstack.isEmpty())
            return false;

        boolean chick = (((Entity)(Object)this) instanceof Chicken && itemstack.getItem() == Items.EGG);
        if (((Entity)(Object)this) instanceof net.minecraft.world.entity.LivingEntity && !this.forceDrops) {
            if (!chick) {
                this.drops.add(org.bukkit.craftbukkit.inventory.CraftItemStack.asBukkitCopy(itemstack));
                return false;
            }
        }
        ItemEntity entityitem = new ItemEntity(this.level,
        		((Entity) (Object) this).getX() + offset.x,
        		((Entity) (Object) this).getY() + offset.y,
        		((Entity) (Object) this).getZ() + offset.z, itemstack);

        entityitem.setDefaultPickUpDelay();

        EntityDropItemEvent event = new EntityDropItemEvent(this.getBukkitEntity(), (org.bukkit.entity.Item) ((EntityBridge)entityitem).getBukkitEntity());
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled())
            return false;
        return this.level.addFreshEntity(entityitem);
    }


    @Override
    public CommandSender getBukkitSender(CommandSourceStack serverCommandSource) {
        return bukkitEntity;
    }

    @Override
    public CraftEntity getBukkitEntityRaw() {
    	return bukkitEntity;
    }
    
    @Override
    public org.bukkit.craftbukkit.entity.CraftEntity getBukkitEntity() {
        if (this.bukkitEntity == null) {
            // Paper start - Folia schedulers
            synchronized (this) {
                if (this.bukkitEntity == null) {
                    return this.bukkitEntity = org.bukkit.craftbukkit.entity.CraftEntity.getEntity(CraftServer.INSTANCE, (Entity) (Object) this);
                }
            }
            // Paper end - Folia schedulers
        }
        return this.bukkitEntity;
    }

    @Inject(at = @At("HEAD"), method = "restoreFrom(Lnet/minecraft/world/entity/Entity;)V")
    public void cardboard$setBukkitHandleForCopy(Entity entity, CallbackInfo ci) {
        // Paper start - Forward CraftEntity in teleport command
        org.bukkit.craftbukkit.entity.CraftEntity bukkitEntity = ((EntityBridge)entity).getBukkitEntityRaw();
        if (bukkitEntity != null) {
            bukkitEntity.setHandle((Entity)(Object)this);
            this.bukkitEntity = bukkitEntity;
        }
        // Paper end - Forward CraftEntity in teleport command
    }
    
    @Override
    public void setProjectileSourceBukkit(ProjectileSource source) {
        this.projectileSource = source;
    }

    @Override
    public ProjectileSource getProjectileSourceBukkit() {
        return projectileSource;
    }

    @Inject(at = @At("HEAD"), method = "setPose(Lnet/minecraft/world/entity/Pose;)V", cancellable = true)
    public void setPoseBF(net.minecraft.world.entity.Pose entitypose, CallbackInfo ci) {
        if (this.cardboard$fixedPose) {
            ci.cancel();
            return;
        }
        if (entitypose == ((Entity)(Object)this).getPose()) {
            ci.cancel();
            return;
        }
        // No Bukkit server on the client; on a remote server Bukkit.server is null
        if (((Entity)(Object)this).level().isClientSide()) return;
        Pose b = Pose.STANDING;
        switch (entitypose) {
            case CROUCHING:
                b = Pose.SNEAKING;
                break;
            case DYING:
                b = Pose.DYING;
                break;
            case FALL_FLYING:
                b = Pose.FALL_FLYING;
                break;
            case LONG_JUMPING:
                // TODO 1.17ify
                break;
            case SLEEPING:
                b = Pose.SLEEPING;
                break;
            case SPIN_ATTACK:
                b = Pose.SPIN_ATTACK;
                break;
            case STANDING:
                b = Pose.STANDING;
                break;
            case SWIMMING:
                b = Pose.SWIMMING;
                break;
            default:
                break;  
        }
        Bukkit.getPluginManager().callEvent(new EntityPoseChangeEvent(this.getBukkitEntity(), b));
    }

    @Inject(at = @At("HEAD"), method = "setAirSupply", cancellable = true)
    public void cardboard$setAir_EntityAirChangeEvent(int i, CallbackInfo ci) {
        // Client entities are never valid, so leave their local air prediction to vanilla
        if (this.level.isClientSide()) return;
        if (!valid) {
            ci.cancel();
            return;
        }

        EntityAirChangeEvent event = new EntityAirChangeEvent(this.getBukkitEntity(), i);
        event.getEntity().getServer().getPluginManager().callEvent(event);

        if (event.isCancelled()) {
            ci.cancel();
            return;
        }
        i = event.getAmount();
    }

    public void removeBF() {
        ((me.isaiah.common.cmixin.IMixinEntity)this).Iremove(IRemoveReason.DISCARDED);
    }

    @Shadow
    public void move(MoverType moveType, Vec3 vec3d) {
    }
    
    /*
    @Shadow
    private TeleportTarget getTeleportTarget(ServerWorld w) {
        return null;
    }
    */

    @Shadow
    public boolean isPushable() {
        return false;
    }

    @Shadow
    public Level level() {
        return null;
    }

    @Shadow
    public float yRot;

    @Shadow
    public float getYRot() {
        return 0;
    }

    /**
     * EntityCombustByBlockEvent
     * 
     * @author Arclight
     * @author Cardboard
     */
    @Redirect(method = "lavaIgnite", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;igniteForSeconds(F)V"))
    public void cardboard$mixinEntity_igniteByLava_EntityCombustByBlockEvent(Entity entity, float seconds) {
        // Client entities have no Bukkit side; on a remote server CraftServer.console is null
        if (this.level.isClientSide()) {
            entity.igniteForSeconds(seconds);
            return;
        }
        if ((Object) this instanceof LivingEntity && ((Entity) (Object) this).remainingFireTicks <= 0) {
            org.bukkit.block.Block damager = null;
            org.bukkit.entity.Entity damagee = this.getBukkitEntity();
            EntityCombustEvent combustEvent = new EntityCombustByBlockEvent(damager, damagee, 15);
            Bukkit.getPluginManager().callEvent(combustEvent);

            if (!combustEvent.isCancelled())
                ((Entity) (Object) this).igniteForSeconds(combustEvent.getDuration());
        } else {
            // This will be called every single tick the entity is in lava, so don't throw an event
            ((Entity) (Object) this).igniteForSeconds(15);
        }
    }

	@Override
	public void cb$setInWorld(boolean b) {
		cardboard$inWorld = b;
	}

	@Override
	public boolean cb$getInWorld() {
		return cardboard$inWorld;
	}

    // TODO
    
    /*
    @Inject(method = "addPassenger", at = @At(value = "INVOKE", target = "Lcom/google/common/collect/ImmutableList;isEmpty()Z"))
    private void fireCardboardEntityMountEvent(Entity passenger, CallbackInfo ci) {
        ActionResult result = CardboardEntityMountEvent.EVENT.invoker().interact(((Entity) (Object) this), passenger);

        if (result == ActionResult.FAIL) {
            ci.cancel();
        }
    }
    */
	
    @org.spongepowered.asm.mixin.Unique
    private org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason cardboard$spawnReason;

    @Override public org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason cardboard$getSpawnReason() {
        return this.cardboard$spawnReason == null ? org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.DEFAULT : this.cardboard$spawnReason;
    }

    @Override public void cardboard$setSpawnReason(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason reason) {
        this.cardboard$spawnReason = reason;
    }

    @org.spongepowered.asm.mixin.Unique private boolean cardboard$freezeLocked;

    @Override public boolean cardboard$isFreezeLocked() {
        return this.cardboard$freezeLocked;
    }

    @Override public void cardboard$lockFreezeTicks(boolean locked) {
        this.cardboard$freezeLocked = locked;
    }

    // Explicit setTicksFrozen remains available to plugins and to the world loader.
    @Inject(method = {"clearFreeze()V", "freezeForTicks(I)V"}, at = @At("HEAD"), cancellable = true)
    private void cardboard$preventFreezeChange(CallbackInfo ci) {
        if (this.cardboard$freezeLocked) ci.cancel();
    }

    @Inject(method = "saveWithoutId", at = @At("TAIL"))
    private void cardboard$savePersistentData(ValueOutput output, CallbackInfo ci) {
        // Unused Bukkit wrappers must not be allocated for every saved native entity.
        if (this.bukkitEntity != null) this.bukkitEntity.storeBukkitValues(output);
        if (this.cardboard$freezeLocked) output.putBoolean("Paper.FreezeLock", true);
        if (this.cardboard$spawnReason != null) output.putString("Paper.SpawnReason", this.cardboard$spawnReason.name());
    }

    @Inject(method = "load", at = @At("TAIL"))
    private void cardboard$loadPersistentData(ValueInput input, CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        this.cardboard$freezeLocked = input.getBooleanOr("Paper.FreezeLock", false);
        var reason = input.getString("Paper.SpawnReason");
        this.cardboard$spawnReason = null;
        if (reason.isPresent()) {
            try {
                this.cardboard$spawnReason = org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.valueOf(reason.get());
            } catch (IllegalArgumentException unknownReason) {
                // Older or modded data may name a reason absent from this API.
            }
        }
        if (!self.level().isClientSide() && CraftServer.INSTANCE != null && input.child("BukkitValues").isPresent()) {
            this.getBukkitEntity().readBukkitValues(input);
        }
    }

	/**
	 * Save Bukkit WorldUUID
	 * 
	 * @author Cardboard
	 */
	@Inject(method = "saveWithoutId", at = @At(value = "INVOKE", shift = At.Shift.AFTER, ordinal = 0, target = "Lnet/minecraft/world/level/storage/ValueOutput;store(Ljava/lang/String;Lcom/mojang/serialization/Codec;Ljava/lang/Object;)V"))
    public void cardboard$writeData_saveBukkitWorldUuid(ValueOutput output, CallbackInfo ci) {
		// ClientLevel has no CraftWorld; the client saves entities for F3+I
		if (this.level.isClientSide()) return;
		output.putLong("WorldUUIDLeast", this.level.cardboard$getWorld().getUID().getLeastSignificantBits());
		output.putLong("WorldUUIDMost", this.level.cardboard$getWorld().getUID().getMostSignificantBits());
    }

    @Inject(method = "isPushable", at = @At("HEAD"), cancellable = true)
    public void isPushablePaper(CallbackInfoReturnable<Boolean> cir) {
        // Paper start - Climbing should not bypass cramming gamerule
        cir.setReturnValue(cardboard$isCollidable(false));
    }

    @Override
    public boolean cardboard$isCollidable(boolean ignoreClimbing) {
        // Paper end - Climbing should not bypass cramming gamerule
        return false;
    }

    // CraftBukkit start - collidable API
    @Override
    public boolean cardboard$canCollideWithBukkit(Entity entity) {
        return this.isPushable();
    }

    @Override
    public float cardboard$getBukkitYaw() {
        return this.yRot;
    }
    // CraftBukkit end
    
    /**
     * Add igniteForSeconds helper method.
     * TODO: Implement callEvent param
     * 
     * @param callEvent
     * @author Cardboard
     */
    public void igniteForSeconds(float seconds, boolean callEvent) {
    	((Entity) (Object) this).igniteForSeconds(seconds);
    }
    
    @Override
    public boolean cardboard$saveAsPassenger(
            ValueOutput output,
            boolean includeNonSaveable,
            boolean forceSerialization,
            boolean includePassengers) {
        if (this.removalReason != null && !this.removalReason.shouldSave() && !forceSerialization) {
            return false;
        }

        final Entity self = (Entity) (Object) this;
        if (!includeNonSaveable && !self.getType().canSerialize()) {
            return false;
        }

        final net.minecraft.resources.Identifier id =
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(self.getType());
        if (id == null) {
            return false;
        }

        output.putString("id", id.toString());

        // Let vanilla serialize the entity, then replace its passenger tree with a
        // Cardboard-controlled one so PLAYER/MISC/FORCE apply recursively without
        // mutating the live entity relationship.
        final java.util.List<Entity> originalPassengers = self.getPassengers();
        self.saveWithoutId(output);
        output.discard("Passengers");

        if (includePassengers && !originalPassengers.isEmpty()) {
            ValueOutput.ValueOutputList passengerOutputs = output.childrenList("Passengers");
            for (Entity passenger : originalPassengers) {
                ValueOutput passengerOutput = passengerOutputs.addChild();
                if (!((EntityBridge) (Object) passenger)
                        .cardboard$saveAsPassenger(
                                passengerOutput,
                                includeNonSaveable,
                                forceSerialization,
                                true)) {
                    passengerOutputs.discardLast();
                }
            }
            if (passengerOutputs.isEmpty()) {
                output.discard("Passengers");
            }
        }

        return true;
    }
    
    private final CommandSource commandSource = new CommandSource() {

        @Override
        public void sendSystemMessage(Component message) {
        }

        // @Override
        public org.bukkit.command.CommandSender getBukkitSender(CommandSourceStack wrapper) {
            return getBukkitEntity();
        }

        @Override
        public boolean acceptsSuccess() {
            return ((ServerLevel) level()).getGameRules().get(net.minecraft.world.level.gamerules.GameRules.COMMAND_BLOCK_OUTPUT);
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return true;
        }
    };
    

    @Inject(method = "isAlliedTo(Lnet/minecraft/world/entity/Entity;)Z", at = @At("RETURN"), cancellable = true)
    private void cardboard$additionalAlliedRules(Entity other, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) {
            org.bukkit.craftbukkit.entity.CraftEntity bukkit = this.getBukkitEntityRaw();
            if (bukkit != null && !bukkit.getAdditionalAlliedRules().isEmpty()) {
                cir.setReturnValue(bukkit.considersEntityAsAlly0(((EntityBridge) other).getBukkitEntity()));
            }
        }
    }
}
