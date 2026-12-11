package org.cardboardpowered.mixin.resources;

import net.minecraft.core.HolderGetter;

import java.util.concurrent.Executor;
import net.minecraft.resources.ResourceManagerRegistryLoadTask;
import org.cardboardpowered.bridge.resources.ResourceManagerRegistryLoadTaskBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ResourceManagerRegistryLoadTask.class)
public class ResourceManagerRegistryLoadTaskMixin implements ResourceManagerRegistryLoadTaskBridge {

    @Unique
    private HolderGetter.Provider cardboard$registryLookup;

    @Inject(method = "load", at = @At("HEAD"))
    private void cardboard$saveRegistryLookup(HolderGetter.Provider context, Executor executor, CallbackInfoReturnable<?> ci) {
        this.cardboard$registryLookup = context;
    }

    @Override
    public HolderGetter.Provider cardboard$registryLookup() {
        return this.cardboard$registryLookup;
    }
}
