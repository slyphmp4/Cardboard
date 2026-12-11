package org.cardboardpowered.mixin.core.registries;

import io.papermc.paper.registry.PaperRegistryAccess;
import net.minecraft.core.Registry;
import net.minecraft.core.WritableRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.BuiltinRegistryBuilder;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(BuiltinRegistryBuilder.class)
public abstract class BuiltInRegistriesMixin {
    @Shadow @Final private WritableRegistry<WritableRegistry<?>> registry;

    @Inject(method = "createContents", at = @At("HEAD"))
    private void cardboard$registerBuiltins(CallbackInfo ci) {
        if (this.registry != BuiltInRegistries.REGISTRY) return;
        for (Registry<?> entry : this.registry) {
            PaperRegistryAccess.instance().registerRegistry(entry);
        }
        try {
            Class.forName(org.bukkit.Registry.class.getName());
        } catch (ClassNotFoundException ex) {
            throw new IllegalStateException("Cannot bootstrap Bukkit registries", ex);
        }
    }

    @Inject(method = "createContents", at = @At("RETURN"))
    private void cardboard$lockBuiltins(CallbackInfo ci) {
        if (this.registry != BuiltInRegistries.REGISTRY) return;
        for (Registry<?> entry : this.registry) {
            PaperRegistryAccess.instance().lockReferenceHolders(entry.key());
        }
    }
}
