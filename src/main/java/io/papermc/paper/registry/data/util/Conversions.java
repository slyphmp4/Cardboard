package io.papermc.paper.registry.data.util;

import net.minecraft.core.HolderGetter;

import io.papermc.paper.registry.RegistryBuilder;
import io.papermc.paper.registry.RegistryBuilderFactory;
import io.papermc.paper.registry.RegistryElement;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.event.RegistryFactory;
import io.papermc.paper.registry.holder.PaperRegistryHolders;
import io.papermc.paper.registry.holder.RegistryHolder;
import io.papermc.paper.registry.set.NamedRegistryKeySetImpl;
import io.papermc.paper.registry.set.RegistryHolderSetBuilder;
import io.papermc.paper.registry.set.RegistryHolderSetBuilderImpl;
import io.papermc.paper.registry.tag.Tag;
import io.papermc.paper.registry.tag.TagKey;
import java.util.function.Function;
import net.minecraft.core.HolderSet;
import com.google.common.base.Preconditions;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JavaOps;
import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.registry.PaperRegistries;
import io.papermc.paper.registry.PaperRegistryBuilder;
import io.papermc.paper.registry.PaperRegistryBuilderFactory;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.data.client.ClientTextureAsset;
import io.papermc.paper.registry.entry.RegistryEntryMeta;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.minecraft.core.ClientAsset;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import org.bukkit.Keyed;
import org.bukkit.craftbukkit.CraftServer;
import org.cardboardpowered.registry.BuilderRegistryInfoLookup;
import io.papermc.paper.adventure.WrapperAwareSerializer;
import org.cardboardpowered.bridge.resources.RegistryInfoLookupBridge;
import org.cardboardpowered.bridge.core.RegistryLookupBridge;
import org.jetbrains.annotations.Contract;
import org.jspecify.annotations.Nullable;

public class Conversions implements RegistryFactory {

    public static Conversions global() {
        final var server = CraftServer.server;
        Preconditions.checkState(server != null, "Global registry access is not available");
        // An integrated world and a native data reload both replace server registries.
        // Do not retain the first world's access through a static conversion context.
        final RegistryAccess access = server.registryAccess();
        return new Conversions(new BuilderRegistryInfoLookup(access, access));
    }

    private final HolderGetter.Provider lookup;
    private final WrapperAwareSerializer serializer;
    private final RegistryOps<Object> javaOps;

    public Conversions(final HolderGetter.Provider lookup) {
        this.lookup = lookup;
        this.serializer = new WrapperAwareSerializer(() -> RegistryOps.create(JavaOps.INSTANCE, lookup));
        this.javaOps = RegistryOps.create(JavaOps.INSTANCE, lookup);
    }

    public <OUT, IN> OUT convert(final IN in, final Codec<OUT> outCodec, final Codec<IN> inCodec) {
        final Object obj = inCodec.encodeStart(this.javaOps, in)
                .getOrThrow(s -> new RuntimeException("Failed to encode input: " + in + "; " + s));
        return outCodec.decode(this.javaOps, obj)
                .getOrThrow(s -> new RuntimeException("Failed to decode to output: " + obj + "; " + s))
                .getFirst();
    }

    public HolderGetter.Provider lookup() {
        return this.lookup;
    }

    public <M> Holder.Reference<M> getReferenceHolder(final ResourceKey<M> key) {
        return this.lookup.lookup(key.registryKey()).orElseThrow().getOrThrow(key);
    }

    @Contract("null -> null; !null -> !null")
    public net.minecraft.network.chat.@Nullable Component asVanilla(final @Nullable Component adventure) {
        if (adventure == null) return null;
        return this.serializer.serialize(adventure);
    }

    public Component asAdventure(final net.minecraft.network.chat.@Nullable Component vanilla) {
        return vanilla == null ? Component.empty() : this.serializer.deserialize(vanilla);
    }

    public ClientTextureAsset asBukkit(final ClientAsset.@Nullable Texture clientTextureAsset) {
        return clientTextureAsset == null ? null : ClientTextureAsset.clientTextureAsset(
                PaperAdventure.asAdventure(clientTextureAsset.id()),
                PaperAdventure.asAdventure(clientTextureAsset.texturePath())
        );
    }

    public ClientAsset.ResourceTexture asVanilla(final @Nullable ClientTextureAsset clientTextureAsset) {
        return clientTextureAsset == null ? null : new ClientAsset.ResourceTexture(
                PaperAdventure.asVanilla(clientTextureAsset.identifier()),
                PaperAdventure.asVanilla(clientTextureAsset.texturePath())
        );
    }

    private static <M, A extends Keyed, B extends PaperRegistryBuilder<M, A>> RegistryEntryMeta.Buildable<M, A, B> getDirectHolderBuildableMeta(final RegistryKey<A> registryKey) {
        final RegistryEntryMeta.Buildable<M, A, B> buildableMeta = PaperRegistries.getBuildableMeta(registryKey);
        Preconditions.checkArgument(buildableMeta.registryTypeMapper().supportsDirectHolders(), "Registry type mapper must support direct holders");
        return buildableMeta;
    }

    public <M, A extends Keyed, B extends PaperRegistryBuilder<M, A>> A createApiInstanceFromBuilder(final RegistryKey<A> registryKey, final Consumer<? super PaperRegistryBuilderFactory<M, A, B>> value) {
        final RegistryEntryMeta.Buildable<M, A, B> meta = getDirectHolderBuildableMeta(registryKey);
        final PaperRegistryBuilderFactory<M, A, B> builderFactory = this.createRegistryBuilderFactory(registryKey, meta);
        value.accept(builderFactory);
        return meta.registryTypeMapper().createBukkit(Holder.direct(builderFactory.requireBuilder().build()));
    }

    public <M, A extends Keyed, B extends PaperRegistryBuilder<M, A>> Holder.Direct<M> createHolderFromBuilder(final RegistryKey<A> registryKey, final Consumer<? super PaperRegistryBuilderFactory<M, A, B>> value) {
        final RegistryEntryMeta.Buildable<M, A, B> meta = getDirectHolderBuildableMeta(registryKey);
        final PaperRegistryBuilderFactory<M, A, B> builderFactory = this.createRegistryBuilderFactory(registryKey, meta);
        value.accept(builderFactory);
        return (Holder.Direct<M>) Holder.direct(builderFactory.requireBuilder().build());
    }

    private <M, A extends Keyed, B extends PaperRegistryBuilder<M, A>> PaperRegistryBuilderFactory<M, A, B> createRegistryBuilderFactory(
            final RegistryKey<A> registryKey,
            final RegistryEntryMeta.Buildable<M, A, B> buildableMeta
    ) {
        final ResourceKey<? extends Registry<M>> resourceRegistryKey = PaperRegistries.registryToNms(registryKey);
        final HolderLookup.RegistryLookup<M> lookupForBuilders = ((RegistryInfoLookupBridge)this.lookup).lookupForValueCopyViaBuilders().lookupOrThrow(resourceRegistryKey);
        return new PaperRegistryBuilderFactory<>(resourceRegistryKey, this, buildableMeta.builderFiller(), ((RegistryLookupBridge)lookupForBuilders)::getValueForCopying);
    }

    public <M, A extends Keyed & RegistryElement.Buildable<A, E, ?>, E> Function<M, E> getEntryCreator(RegistryKey<A> key) {
        RegistryEntryMeta.Buildable<M, A, ?> meta = PaperRegistries.getBuildableMeta(key);
        // Cardboard's typed builders also implement the read-only entry interface.
        // Construct a fresh snapshot so a plugin cannot mutate the native value.
        return value -> (E) meta.builderFiller().fill(this, value);
    }

    public <M> Holder.Reference<M> getReferenceHolder(TypedKey<?> key) {
        return this.getReferenceHolder(PaperRegistries.<M, Object>toNms((TypedKey<Object>) key));
    }

    @Override
    public <V extends Keyed> Tag<V> getOrCreateTag(final TagKey<V> tagKey) {
        final HolderGetter<Object> holderGetter = this.lookup().lookup(PaperRegistries.registryToNms(tagKey.registryKey())).orElseThrow();
        final HolderSet.Named<?> tagSet = holderGetter.getOrThrow(PaperRegistries.toNms(tagKey));
        return new NamedRegistryKeySetImpl<>(tagKey, tagSet);
    }

    @Override
    public <V extends Keyed & RegistryElement.Buildable<V, E, B>, E, B extends RegistryBuilder<V>> RegistryHolder.Reference<V, E> getOrCreateReferenceHolder(final TypedKey<V> key) {
        final Holder.Reference<Object> reference = this.getReferenceHolder(key);
        return PaperRegistryHolders.createReference(reference, this.getEntryCreator(key.registryKey()));
    }

    @Override
    public <V extends Keyed & RegistryElement.Inlineable<V, E, B>, E, B extends RegistryBuilder<V>> RegistryHolder.Inlined<V, E> createInlinedHolder(final RegistryKey<V> registryKey, final Consumer<RegistryBuilderFactory<V, ? extends B>> value) {
        final Holder.Direct<Object> directHolder = this.createHolderFromBuilder(registryKey, value);
        return PaperRegistryHolders.createInlined(registryKey, directHolder, this.getEntryCreator(registryKey));
    }

    @Override
    public <V extends Keyed & RegistryElement.Inlineable<V, E, B>, E, B extends RegistryBuilder<V>> RegistryHolderSetBuilder<V, E, B> createSetBuilder(final RegistryKey<V> registryKey) {
        return new RegistryHolderSetBuilderImpl<>(registryKey, this);
    }
}
