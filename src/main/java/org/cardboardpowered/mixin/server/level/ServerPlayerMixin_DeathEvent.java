package org.cardboardpowered.mixin.server.level;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.authlib.GameProfile;
import io.papermc.paper.adventure.PaperAdventure;
import java.util.ArrayList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.CombatTracker;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.EnchantmentEffectComponents;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.cardboardpowered.bridge.world.entity.EntityBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin_DeathEvent extends Player {
    @Unique private boolean cardboard$keepLevel;
    @Unique private int cardboard$newLevel;
    @Unique private int cardboard$newTotalExp;
    @Unique private int cardboard$newExp;

    protected ServerPlayerMixin_DeathEvent(Level level, GameProfile profile) {
        super(level, profile);
    }

    @Inject(method = "die", at = @At("HEAD"), cancellable = true)
    private void cardboard$beforeDeath(DamageSource source, CallbackInfo ci,
                                       @Share("death") LocalRef<PlayerDeathEvent> result) {
        ServerPlayer player = (ServerPlayer) (Object) this;
        if (player.isRemoved()) {
            ci.cancel();
            return;
        }

        GameRules rules = player.level().getGameRules();
        boolean keep = rules.get(GameRules.KEEP_INVENTORY) || player.isSpectator();
        var inventory = player.getInventory();
        var loot = new ArrayList<org.bukkit.inventory.ItemStack>(inventory.getContainerSize());
        if (!keep) {
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (!stack.isEmpty() && !EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)) {
                    loot.add(CraftItemStack.asCraftMirror(stack));
                }
            }
        }
        if (!player.isSpectator() && this.shouldDropLoot(player.level())) {
            this.dropFromLootTable(player.level(), source, player.lastHurtByPlayerMemoryTime > 0);
        }
        var extra = ((EntityBridge) player).cardboard_getDrops();
        loot.addAll(extra);
        extra.clear();

        PlayerDeathEvent event = CraftEventFactory.callPlayerDeathEvent(player, source, loot,
                PaperAdventure.asAdventure(player.getCombatTracker().getDeathMessage()), rules.get(GameRules.SHOW_DEATH_MESSAGES), keep);
        if (event.isCancelled()) {
            if (player.getHealth() <= 0) player.setHealth((float) event.getReviveHealth());
            ci.cancel();
            return;
        }
        result.set(event);
        cardboard$keepLevel = event.getKeepLevel();
        cardboard$newLevel = event.getNewLevel();
        cardboard$newTotalExp = event.getNewTotalExp();
        cardboard$newExp = event.getNewExp();
        if (player.containerMenu != player.inventoryMenu) this.closeContainer();
    }

    // Use vanilla's silent branch, including its combat packet. Muting chat
    // must not skip the rest of die(), in particular drops and statistics.
    @ModifyExpressionValue(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/gamerules/GameRules;get(Lnet/minecraft/world/level/gamerules/GameRule;)Ljava/lang/Object;",
            ordinal = 0))
    private Object cardboard$showDeathMessage(Object original, @Share("death") LocalRef<PlayerDeathEvent> result) {
        PlayerDeathEvent event = result.get();
        return event.getShowDeathMessages() && event.deathMessage() != null
                && !net.kyori.adventure.text.Component.empty().equals(event.deathMessage());
    }

    @Redirect(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/damagesource/CombatTracker;getDeathMessage()Lnet/minecraft/network/chat/Component;"))
    private Component cardboard$deathMessage(CombatTracker tracker, @Share("death") LocalRef<PlayerDeathEvent> result) {
        return PaperAdventure.asVanilla(result.get().deathMessage());
    }

    @ModifyArg(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ClientboundPlayerCombatKillPacket;<init>(ILnet/minecraft/network/chat/Component;)V"), index = 1)
    private Component cardboard$deathScreen(Component message, @Share("death") LocalRef<PlayerDeathEvent> result) {
        var override = result.get().deathScreenMessageOverride();
        return override == null ? message : PaperAdventure.asVanilla(override);
    }

    @Redirect(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;dropAllDeathLoot(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;)V"))
    private void cardboard$applyDeathDrops(ServerPlayer player, ServerLevel level, DamageSource source,
                                           @Share("death") LocalRef<PlayerDeathEvent> result) {
        PlayerDeathEvent event = result.get();
        // Item drops have already gone through CraftEventFactory. Recomputing
        // vanilla XP here would pay players twice when a plugin stores it.
        if (event.shouldDropExperience() && event.getDroppedExp() > 0) {
            ExperienceOrb.award(level, player.position(), event.getDroppedExp());
        }
        if (event.getKeepInventory()) return;
        var inventory = player.getInventory();
        var keep = new ArrayList<>(event.getItemsToKeep());
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.isEmpty()) continue;
            if (!keep.isEmpty() && !EnchantmentHelper.has(stack, EnchantmentEffectComponents.PREVENT_EQUIPMENT_DROP)
                    && keep.remove(CraftItemStack.asCraftMirror(stack))) continue;
            inventory.setItem(slot, ItemStack.EMPTY);
        }
        for (var item : keep) {
            if (item != null && !item.isEmpty()) event.getEntity().getInventory().addItem(item);
        }
    }

    // ServerPlayerBridge.reset(). Cardboard reuses the same player on respawn.
    public void reset() {
        ServerPlayer player = (ServerPlayer) (Object) this;
        this.dead = false;
        this.deathTime = 0;
        this.stopUsingItem();
        this.setRemainingFireTicks(0);
        this.setAirSupply(this.getMaxAirSupply());
        this.fallDistance = 0;
        this.setDeltaMovement(0, 0, 0);
        player.foodData = new net.minecraft.world.food.FoodData();
        this.removeAllEffects();
        this.setHealth(this.getMaxHealth());
        player.lastSentHealth = -1;
        player.lastSentFood = -1;
        player.lastSentExp = -1;
        if (!cardboard$keepLevel) {
            player.experienceLevel = cardboard$newLevel;
            player.totalExperience = cardboard$newTotalExp;
            player.experienceProgress = 0;
            if (cardboard$newExp != 0) player.giveExperiencePoints(cardboard$newExp);
        }
        cardboard$keepLevel = false;
        cardboard$newLevel = cardboard$newTotalExp = cardboard$newExp = 0;
    }
}
