package org.cardboardpowered.bridge.commands;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;

public interface CommandsBridge {
    CommandDispatcher<CommandSourceStack> cardboard$dispatcher();

    static CommandDispatcher<CommandSourceStack> dispatcher(Commands commands) {
        return ((CommandsBridge) (Object) commands).cardboard$dispatcher();
    }
}
