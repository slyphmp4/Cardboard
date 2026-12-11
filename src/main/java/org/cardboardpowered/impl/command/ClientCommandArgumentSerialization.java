package org.cardboardpowered.impl.command;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import net.minecraft.commands.arguments.BooleanArgument;
import net.minecraft.commands.arguments.DoubleArgument;
import net.minecraft.commands.arguments.FloatArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.LongArgument;
import net.minecraft.commands.arguments.SerializableArgument;
import net.minecraft.commands.arguments.StringArgument;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Converts plugin Brigadier arguments into types the vanilla client can decode. */
public final class ClientCommandArgumentSerialization {
    private static final Logger LOGGER = LogManager.getLogger("Cardboard|Commands");
    private static final Set<Class<?>> REPORTED = ConcurrentHashMap.newKeySet();

    private ClientCommandArgumentSerialization() {}

    /** Resolve only declared client types; parsing stays on the original API argument. */
    public static ArgumentType<?> nativeType(ArgumentType<?> type) {
        var seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<ArgumentType<?>, Boolean>());
        for (int depth = 0; depth < 64; depth++) {
            if (type == null || !seen.add(type)) throw new IllegalArgumentException("Cyclic or null native argument type");
            if (type instanceof io.papermc.paper.command.brigadier.argument.VanillaArgumentProviderImpl.NativeWrapperArgumentType<?, ?> wrapper) {
                type = wrapper.nativeNmsArgumentType();
            } else if (type instanceof io.papermc.paper.command.brigadier.argument.CustomArgumentType<?, ?> custom) {
                type = custom.getNativeType();
            } else return type;
        }
        throw new IllegalArgumentException("Native argument type nesting exceeds 64 wrappers");
    }

    public static ArgumentType<?> forClient(ArgumentType<?> type) {
        type = nativeType(type);
        if (type instanceof SerializableArgument.BrigadierWrapper<?>) return type;
        if (type instanceof StringArgumentType string) {
            return switch (string.getType()) {
                case SINGLE_WORD -> StringArgument.word();
                case QUOTABLE_PHRASE -> StringArgument.string();
                case GREEDY_PHRASE -> StringArgument.greedyString();
            };
        }
        if (type instanceof IntegerArgumentType integer) return IntegerArgument.integer(integer.getMinimum(), integer.getMaximum());
        if (type instanceof LongArgumentType number) return LongArgument.longArg(number.getMinimum(), number.getMaximum());
        if (type instanceof FloatArgumentType number) return FloatArgument.floatArg(number.getMinimum(), number.getMaximum());
        if (type instanceof DoubleArgumentType number) return DoubleArgument.doubleArg(number.getMinimum(), number.getMaximum());
        if (type instanceof BoolArgumentType) return BooleanArgument.bool();
        if (REPORTED.add(type.getClass())) {
            LOGGER.warn("Plugin argument {} has no client serializer, sending it as a string", type.getClass().getName());
        }
        return StringArgument.string();
    }
}
