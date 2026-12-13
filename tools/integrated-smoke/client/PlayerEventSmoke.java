package org.cardboardpowered.smoke;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.util.Vector;

/** Use a controlled hit on two real LAN players, independent of packet timing and aim. */
final class PlayerEventSmoke {
    static void verify(Plugin plugin, Player owner, CraftPlayer guest) {
        var mode = guest.getGameMode();
        var health = guest.getHandle().getHealth();
        var velocity = guest.getVelocity();
        int cooldown = guest.getNoDamageTicks();
        var arrow = owner.launchProjectile(Arrow.class, new Vector(1.5, 0, 0));
        class Gate implements Listener {
            int hits;
            final List<EntityDamageByEntityEvent> damages = new ArrayList<>();
            @EventHandler public void hit(ProjectileHitEvent event) {
                if (arrow.equals(event.getEntity()) && guest.equals(event.getHitEntity())) {
                    event.setCancelled(++hits == 1);
                }
            }
            @EventHandler public void damage(EntityDamageByEntityEvent event) {
                if (arrow.equals(event.getDamager()) && guest.equals(event.getEntity())) {
                    damages.add(event);
                    event.setDamage(1.0);
                }
            }
        }
        var gate = new Gate();
        try {
            guest.setGameMode(GameMode.SURVIVAL);
            verifyPotion(plugin, guest);
            boolean scaled = guest.isHealthScaled();
            double scale = guest.getHealthScale();
            try {
                guest.setHealthScale(8);
                if (guest.getHealth() != health || guest.getHandle().getHealth() != health)
                    throw new AssertionError("Changing health scale modified actual health");
            } finally {
                guest.setHealthScale(scale);
                guest.setHealthScaled(scaled);
            }
            guest.setNoDamageTicks(0);
            if (!owner.equals(arrow.getShooter()) || !arrow.isValid()) throw new AssertionError("Missing player shooter");
            Bukkit.getPluginManager().registerEvents(gate, plugin);
            arrow.hitEntity(guest);
            if (gate.hits != 1 || !gate.damages.isEmpty() || !arrow.isValid()
                    || guest.getHealth() != health || guest.getHandle().getHealth() != health
                    || !guest.getVelocity().equals(velocity)) throw new AssertionError("Cancelled PvP hit changed state");
            arrow.hitEntity(guest);
            if (gate.hits != 2 || gate.damages.size() != 1
                    || guest.getHealth() != health - 1 || guest.getHandle().getHealth() != health - 1)
                throw new AssertionError("PvP events=" + gate.hits + "/" + gate.damages.size()
                        + " mode=" + guest.getGameMode() + " loaded=" + guest.getHandle().connection.hasClientLoaded()
                        + " health=" + health + " -> " + guest.getHealth() + "/" + guest.getHandle().getHealth());
            var damage = gate.damages.getFirst();
            if (damage.getCause() != EntityDamageEvent.DamageCause.PROJECTILE
                    || !arrow.equals(damage.getDamageSource().getDirectEntity())
                    || !owner.equals(damage.getDamageSource().getCausingEntity()))
                throw new AssertionError("PvP damage lost projectile or player");
            System.out.println("PLAYER_PVP_PASS hits=2 cancelled=1 damage=1 shooter=" + owner.getName());
        } finally {
            HandlerList.unregisterAll(gate);
            arrow.remove();
            guest.setHealth(health);
            guest.setNoDamageTicks(cooldown);
            guest.setVelocity(velocity);
            guest.setGameMode(mode);
        }
    }

    private static void verifyPotion(Plugin plugin, CraftPlayer guest) {
        var nativeGuest = guest.getHandle();
        var previous = nativeGuest.getItemInHand(InteractionHand.OFF_HAND).copy();
        var bottle = new ItemStack(Material.POTION);
        var meta = (PotionMeta) bottle.getItemMeta();
        meta.setBasePotionType(PotionType.SWIFTNESS);
        if (!bottle.setItemMeta(meta)) throw new AssertionError("Could not encode Swiftness potion");
        class Drinks implements Listener {
            int calls;
            final List<EntityPotionEffectEvent> effects = new ArrayList<>();
            @EventHandler public void consume(PlayerItemConsumeEvent event) {
                if (guest.equals(event.getPlayer()) && event.getHand() == EquipmentSlot.OFF_HAND) {
                    event.setCancelled(++calls == 1);
                }
            }
            @EventHandler public void effect(EntityPotionEffectEvent event) {
                if (guest.equals(event.getEntity()) && event.getModifiedType().equals(PotionEffectType.SPEED)) effects.add(event);
            }
        }
        var drinks = new Drinks();
        Bukkit.getPluginManager().registerEvents(drinks, plugin);
        try {
            nativeGuest.setItemInHand(InteractionHand.OFF_HAND, CraftItemStack.asNMSCopy(bottle));
            guest.startUsingItem(EquipmentSlot.OFF_HAND);
            guest.setActiveItemRemainingTime(1);
            if (guest.getActiveItem().getType() != Material.POTION || guest.getActiveItemRemainingTime() != 1)
                throw new AssertionError("Unexpected active potion or duration");
            guest.completeUsingActiveItem();
            if (drinks.calls != 1 || !drinks.effects.isEmpty() || guest.hasActiveItem()
                    || !nativeGuest.getItemInHand(InteractionHand.OFF_HAND).is(Items.POTION))
                throw new AssertionError("Cancelled potion changed inventory or applied an effect");
            guest.startUsingItem(EquipmentSlot.OFF_HAND);
            guest.completeUsingActiveItem();
            if (drinks.calls != 2 || drinks.effects.size() != 1
                    || drinks.effects.getFirst().getCause() != EntityPotionEffectEvent.Cause.POTION_DRINK
                    || !guest.hasPotionEffect(PotionEffectType.SPEED)
                    || !nativeGuest.getItemInHand(InteractionHand.OFF_HAND).is(Items.GLASS_BOTTLE))
                throw new AssertionError("Allowed potion calls=" + drinks.calls + ", effects="
                        + drinks.effects.stream().map(EntityPotionEffectEvent::getCause).toList()
                        + ", held=" + nativeGuest.getItemInHand(InteractionHand.OFF_HAND));
            System.out.println("PLAYER_POTION_PASS offhand=1 cancelled=1 effect=1 bottle=1");
        } finally {
            HandlerList.unregisterAll(drinks);
            guest.clearActiveItem();
            guest.removePotionEffect(PotionEffectType.SPEED);
            nativeGuest.setItemInHand(InteractionHand.OFF_HAND, previous);
        }
    }
}
