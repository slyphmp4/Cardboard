package org.cardboardpowered.mixin.world.level.levelgen;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.levelgen.structure.templatesystem.loader.ResourceManagerTemplateSource;
import org.cardboardpowered.bridge.world.level.levelgen.StructureTemplateManagerBridge;
import org.cardboardpowered.impl.world.TerralithTemplateLoader;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(StructureTemplateManager.class)
public abstract class StructureTemplateManagerMixin implements StructureTemplateManagerBridge {
    @Shadow @Final private ResourceManagerTemplateSource resourceManagerSource;

    @WrapOperation(method = "get(Lnet/minecraft/resources/Identifier;)Ljava/util/Optional;", require = 1, allow = 1,
        at = @At(value = "INVOKE", target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)Ljava/lang/Object;"))
    private Object cardboard$isolateTerralithLoad(Map<?, ?> repository, Object key, Function<?, ?> loader,
            Operation<Object> original) {
        if (key instanceof Identifier id && TerralithTemplateLoader.shouldIsolate(id.getNamespace())
                && repository.get(key) == null) {
            return TerralithTemplateLoader.load(() -> original.call(repository, key, loader));
        }
        return original.call(repository, key, loader);
    }

    @Override @Accessor("structureRepository")
    public abstract Map<Identifier, Optional<StructureTemplate>> cardboard$getRepository();

    @Override @Invoker("tryLoad")
    public abstract Optional<StructureTemplate> cardboard$tryLoad(Identifier id);

    @Override
    public StructureTemplate cardboard$read(CompoundTag tag) {
        return ((TemplateSourceAccessor) (Object) this.resourceManagerSource).cardboard$readTag(tag);
    }
}
