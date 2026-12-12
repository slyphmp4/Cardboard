package org.cardboardpowered.registry;

import io.papermc.paper.registry.RegistryBuilder;
import io.papermc.paper.registry.RegistryBuilderFactory;
import io.papermc.paper.registry.RegistryElement;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.RegistryBuilderProvider;
import io.papermc.paper.registry.data.util.Conversions;
import io.papermc.paper.registry.holder.PaperReferenceHolder;
import io.papermc.paper.registry.holder.RegistryHolder;
import java.util.Objects;
import java.util.function.Consumer;
import net.minecraft.core.Holder;
import org.bukkit.Keyed;

/** Resolve builders against the active server after each data reload or world switch. */
public final class CardboardRegistryBuilderProvider implements RegistryBuilderProvider {
    @Override
    @SuppressWarnings("unchecked")
    public <T extends RegistryElement.Inlineable<T, ?, B> & Keyed, B extends RegistryBuilder<T>> T create(
            RegistryKey<T> key, Consumer<RegistryBuilderFactory<T, ? extends B>> configure) {
        return Conversions.global().createApiInstanceFromBuilder(key, factory ->
                configure.accept((RegistryBuilderFactory<T, ? extends B>) (RegistryBuilderFactory<?, ?>) factory));
    }

    @Override
    public <T extends RegistryElement.Buildable<T, E, ?>, E> RegistryHolder.Reference<T, E> createTransientReferenceHolder(TypedKey<T> key) {
        return new Pending<>(Objects.requireNonNull(key, "key"));
    }

    // Bootstrap can reference a key before a world (and hence a bound registry) exists.
    private record Pending<T extends RegistryElement.Buildable<T, E, ?>, E>(TypedKey<T> key)
            implements PaperReferenceHolder<T, E, Object> {
        @Override public RegistryKey<T> registryKey() { return key.registryKey(); }
        @Override public Holder.Reference<Object> getHolder(Conversions conversions) {
            return conversions.getReferenceHolder(key);
        }
        @Override public T value() { throw new IllegalStateException("Unbound registry key " + key); }
        @Override public E entry() { throw new IllegalStateException("Unbound registry key " + key); }
        @Override public int hashCode() { return key.hashCode(); }
        @Override public boolean equals(Object other) {
            return other instanceof RegistryHolder.Reference<?, ?> ref && key.equals(ref.key());
        }
    }
}
