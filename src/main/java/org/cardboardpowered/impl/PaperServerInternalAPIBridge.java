package org.cardboardpowered.impl;

import io.papermc.paper.InternalAPIBridge;
import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.datacomponent.item.PaperResolvableProfile;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import io.papermc.paper.entity.poi.PoiType.Occupancy;
import io.papermc.paper.world.damagesource.CombatEntry;
import io.papermc.paper.world.damagesource.FallLocationType;
import io.papermc.paper.world.damagesource.PaperCombatEntryWrapper;
import io.papermc.paper.world.damagesource.PaperCombatTrackerWrapper;
import io.papermc.paper.entity.poi.PaperPoiType;

import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import net.kyori.adventure.text.Component;
import net.minecraft.Optionull;
import net.minecraft.world.damagesource.FellFromLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.Mannequin;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import org.bukkit.GameRule;
import org.bukkit.block.Biome;
import org.bukkit.craftbukkit.CraftGameRule;
import org.bukkit.craftbukkit.block.CraftBiome;
import org.bukkit.craftbukkit.damage.CraftDamageEffect;
import org.bukkit.craftbukkit.damage.CraftDamageSource;
import org.bukkit.craftbukkit.entity.CraftMannequin;
// import org.bukkit.craftbukkit.entity.CraftLivingEntity;
import org.bukkit.damage.DamageEffect;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Pose;
import org.bukkit.craftbukkit.entity.CraftLivingEntity;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import com.destroystokyo.paper.PaperSkinParts;
import com.destroystokyo.paper.SkinParts.Mutable;

@NullMarked
public class PaperServerInternalAPIBridge implements InternalAPIBridge {

    public static final PaperServerInternalAPIBridge INSTANCE = new PaperServerInternalAPIBridge();

    public DamageEffect getDamageEffect(String key) {
        return CraftDamageEffect.getById(key);
    }

    public Biome constructLegacyCustomBiome() {
        class Holder {
            static final Biome LEGACY_CUSTOM = new CraftBiome.LegacyCustomBiomeImpl();

            Holder(PaperServerInternalAPIBridge this$0) {
            }
        }
        return Holder.LEGACY_CUSTOM;
    }

    public CombatEntry createCombatEntry(org.bukkit.entity.LivingEntity entity, DamageSource damageSource, float damage) {
        LivingEntity mob = ((CraftLivingEntity)entity).getHandle();
        FellFromLocation fallLocation = FellFromLocation.getCurrentFellFromLocation(mob);
        return this.createCombatEntry(((CraftDamageSource)damageSource).getHandle(), damage, fallLocation, (float)mob.fallDistance);
    }

    public CombatEntry createCombatEntry(DamageSource damageSource, float damage, @Nullable FallLocationType fallLocationType, float fallDistance) {
        return this.createCombatEntry(((CraftDamageSource)damageSource).getHandle(), damage, Optionull.map(fallLocationType, PaperCombatTrackerWrapper::paperToMinecraft), fallDistance);
    }

    private CombatEntry createCombatEntry(net.minecraft.world.damagesource.DamageSource damageSource, float damage, @Nullable FellFromLocation fallLocation, float fallDistance) {
        return new PaperCombatEntryWrapper(new net.minecraft.world.damagesource.CombatEntry(damageSource, damage, fallLocation, fallDistance));
    }

    public Predicate<CommandSourceStack> restricted(Predicate<CommandSourceStack> predicate, boolean restricted) {
        record RestrictedPredicate(Predicate<CommandSourceStack> predicate, boolean restricted) implements Predicate<CommandSourceStack>, org.cardboardpowered.bridge.commands.RestrictedCommandPredicate
        {
            @Override
            public boolean test(CommandSourceStack commandSourceStack) {
                return this.predicate.test(commandSourceStack);
            }
        }
        return new RestrictedPredicate(predicate, restricted);
    }

	@Override
	public ResolvableProfile defaultMannequinProfile() {
		return new PaperResolvableProfile(Mannequin.DEFAULT_PROFILE);
	}

	@Override
	public Mutable allSkinParts() {
		return new PaperSkinParts.Mutable(Mannequin.ALL_LAYERS);
	}

	@Override
	public Component defaultMannequinDescription() {
		return PaperAdventure.asAdventure(Mannequin.DEFAULT_DESCRIPTION);
	}

	@Override
	public <MODERN, LEGACY> GameRule<LEGACY> legacyGameRuleBridge(
			GameRule<MODERN> rule, Function<LEGACY, MODERN> fromLegacyToModern, Function<MODERN, LEGACY> toLegacyFromModern, Class<LEGACY> legacyClass
			) {
		return CraftGameRule.wrap(rule, fromLegacyToModern, toLegacyFromModern, legacyClass);
	}

	@Override
	public Set<Pose> validMannequinPoses() {
		return CraftMannequin.VALID_POSES;
	}

    @Override
    public Occupancy createOccupancy(final String enumNameEntry) {
        return new PaperPoiType.PaperOccupancy(
                PoiManager.Occupancy.valueOf(enumNameEntry)
        );
    }


    // 26.2: Paper moved the adventure serializer accessors off UnsafeValues onto InternalAPIBridge
    @Override
    public net.kyori.adventure.text.flattener.ComponentFlattener componentFlattener() {
        return io.papermc.paper.adventure.PaperAdventure.FLATTENER;
    }


    // 26.2: Paper split these off UnsafeValues onto InternalAPIBridge.
    // The implementations still live on CraftMagicNumbers, so delegate rather than duplicate.
    private static final org.bukkit.craftbukkit.util.CraftMagicNumbers MN =
            org.bukkit.craftbukkit.util.CraftMagicNumbers.INSTANCE;

    @Override
    public DamageSource.Builder createDamageSourceBuilder(org.bukkit.damage.DamageType damageType) {
        return new org.bukkit.craftbukkit.damage.CraftDamageSourceBuilder(damageType);
    }

    @Override
    public String getTranslationKey(org.bukkit.entity.EntityType entityType) {
        return org.bukkit.craftbukkit.entity.CraftEntityType.bukkitToMinecraft(entityType).getDescriptionId();
    }

    @Override
    public org.bukkit.entity.SpawnCategory getSpawnCategory(org.bukkit.entity.EntityType entityType) {
        return org.bukkit.craftbukkit.util.CraftSpawnCategory.toBukkit(
                org.bukkit.craftbukkit.entity.CraftEntityType.bukkitToMinecraft(entityType).getCategory());
    }

    @Override
    public org.bukkit.inventory.ItemStack deserializeItem(byte[] data) {
        return MN.deserializeItem(data);
    }

    @Override
    public boolean hasDefaultEntityAttributes(org.bukkit.NamespacedKey entityKey) {
        return MN.hasDefaultEntityAttributes(entityKey);
    }

    @Override
    public org.bukkit.attribute.Attributable getDefaultEntityAttributes(org.bukkit.NamespacedKey entityKey) {
        return MN.getDefaultEntityAttributes(entityKey);
    }

    @Override
    public String getStatisticCriteriaKey(org.bukkit.Statistic statistic) {
        return MN.getStatisticCriteriaKey(statistic);
    }

    @Override
    public io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager<org.bukkit.plugin.Plugin>
            createPluginLifecycleEventManager(org.bukkit.plugin.java.JavaPlugin plugin,
                                              java.util.function.BooleanSupplier registrationCheck) {
        return MN.createPluginLifecycleEventManager(plugin, registrationCheck);
    }

    @Override
    public org.bukkit.inventory.ItemStack createEmptyStack() {
        return MN.createEmptyStack();
    }

    @Override
    public Component resolveWithContext(Component component, org.bukkit.command.@Nullable CommandSender context,
                                        org.bukkit.entity.@Nullable Entity scoreboardSubject,
                                        boolean bypassPermissions) throws java.io.IOException {
        net.minecraft.commands.CommandSourceStack source =
                context != null ? org.bukkit.craftbukkit.command.VanillaCommandWrapper.getListener(context) : null;
        if (source != null && bypassPermissions) {
            source = source.withMaximumPermission(net.minecraft.server.permissions.PermissionSet.ALL_PERMISSIONS);
        }

        try {
            final net.minecraft.network.chat.ResolutionContext.Builder builder =
                    net.minecraft.network.chat.ResolutionContext.builder();
            if (source != null) {
                builder.withSource(source);
            }
            if (scoreboardSubject != null) {
                builder.withEntityOverride(
                        ((org.bukkit.craftbukkit.entity.CraftEntity) scoreboardSubject).getHandle());
            }
            return io.papermc.paper.adventure.PaperAdventure.asAdventure(
                    net.minecraft.network.chat.ComponentUtils.resolve(
                            builder.build(),
                            io.papermc.paper.adventure.PaperAdventure.asVanilla(component)));
        } catch (final com.mojang.brigadier.exceptions.CommandSyntaxException ex) {
            throw new java.io.IOException(ex);
        }
    }

    @Override
    public com.destroystokyo.paper.util.VersionFetcher getVersionFetcher() {
        return new com.destroystokyo.paper.util.VersionFetcher.DummyVersionFetcher();
    }


    @Override
    public <C> io.papermc.paper.persistence.PersistentDataKey<C> createPersistentDataKey(
            net.kyori.adventure.key.Key key, org.bukkit.persistence.PersistentDataType<?, C> type) {
        var namespaced = new org.bukkit.NamespacedKey(key.namespace(), key.value());
        return new io.papermc.paper.persistence.PaperPersistentDataKey<>(namespaced, type);
    }

    @Override
    public org.bukkit.enchantments.EnchantmentOffer[] rollEnchantmentOffers(
            org.bukkit.inventory.ItemStack target, int seed, int shelves, int amount) {
        var stack = org.bukkit.craftbukkit.inventory.CraftItemStack.asNMSCopy(target);
        var registry = org.bukkit.craftbukkit.CraftRegistry.getMinecraftRegistry()
                .lookupOrThrow(net.minecraft.core.registries.Registries.ENCHANTMENT);
        var tag = registry.get(net.minecraft.tags.EnchantmentTags.IN_ENCHANTING_TABLE);
        var random = net.minecraft.util.RandomSource.create(seed);
        int[] costs = new int[amount];
        for (int slot = 0; slot < amount; slot++) {
            costs[slot] = net.minecraft.world.item.enchantment.EnchantmentHelper.getEnchantmentCost(random, slot, shelves, stack);
            if (costs[slot] < slot + 1) costs[slot] = 0;
        }
        var offers = new org.bukkit.enchantments.EnchantmentOffer[amount];
        for (int slot = 0; slot < amount; slot++) {
            if (costs[slot] <= 0 || tag.isEmpty()) continue;
            random.setSeed(seed + slot);
            var choices = net.minecraft.world.item.enchantment.EnchantmentHelper.selectEnchantment(random, stack, costs[slot], tag.get().stream());
            if (stack.is(net.minecraft.world.item.Items.BOOK) && choices.size() > 1) choices.remove(random.nextInt(choices.size()));
            if (!choices.isEmpty()) {
                var selected = choices.get(random.nextInt(choices.size()));
                offers[slot] = new org.bukkit.enchantments.EnchantmentOffer(
                        org.bukkit.craftbukkit.enchantments.CraftEnchantment.minecraftHolderToBukkit(selected.enchantment()),
                        selected.level(), costs[slot]);
            }
        }
        return offers;
    }

    @Override
    public Predicate<CommandSourceStack> hasPermission(String permission) {
        java.util.Objects.requireNonNull(permission, "permission");
        return source -> source.getSender().hasPermission(permission);
    }
}
