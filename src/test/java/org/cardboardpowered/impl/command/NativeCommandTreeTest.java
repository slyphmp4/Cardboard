package org.cardboardpowered.impl.command;

import static org.junit.jupiter.api.Assertions.*;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import io.papermc.paper.command.brigadier.argument.CustomArgumentType;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

final class NativeCommandTreeTest {
    @Test void nativeViewKeepsApiResultsAndCustomSuggestions() throws Exception {
        var value = new AtomicInteger();
        var nativeType = StringArgumentType.word();
        var converted = new CustomArgumentType.Converted<Integer, String>() {
            @Override public ArgumentType<String> getNativeType() { return nativeType; }
            @Override public Integer convert(String word) { return word.length(); }
            @Override public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
                return builder.suggest("example").buildFuture();
            }
        };
        var original = LiteralArgumentBuilder.<Object>literal("probe")
                .then(RequiredArgumentBuilder.<Object, Integer>argument("word", converted).executes(context -> {
                    value.set(context.getArgument("word", Integer.class)); return 7;
                })).build();
        var copied = NativeCommandTree.copy(original);
        assertSame(nativeType, ((ArgumentCommandNode<?, ?>) copied.getChild("word")).getType());
        assertSame(converted, ((ArgumentCommandNode<?, ?>) original.getChild("word")).getType());
        var dispatcher = new CommandDispatcher<Object>(new NativeCommandTree.Root<>()); dispatcher.getRoot().addChild(original);
        assertSame(nativeType, ((ArgumentCommandNode<?, ?>) dispatcher.getRoot().getChild("probe").getChild("word")).getType());
        assertEquals(7, dispatcher.execute("probe example", new Object()));
        assertEquals(7, value.get());
        assertEquals("example", dispatcher.getCompletionSuggestions(dispatcher.parse("probe ex", new Object())).get().getList().getFirst().getText());
        // 26.4 rebuilds arguments for both the parse and suggestion trees.
        var downstream = new CommandDispatcher<Object>();
        var generic = RequiredArgumentBuilder.<Object, String>argument("word", nativeType)
                .executes(copied.getChild("word").getCommand()).build();
        var restored = NativeCommandTree.inheritParser(copied.getChild("word"), generic);
        downstream.getRoot().addChild(restored);
        assertSame(nativeType, ((ArgumentCommandNode<?, ?>) restored).getType());
        value.set(0);
        assertEquals(7, downstream.execute("rebuilt", new Object()));
        assertEquals(7, value.get());
        // Copying a native view again must not discard its API converter.
        var again = new CommandDispatcher<Object>(); again.getRoot().addChild(NativeCommandTree.copy(copied));
        value.set(0); assertEquals(7, again.execute("probe again", new Object())); assertEquals(5, value.get());
    }

    @Test void redirectsAndForksStayInsideTheCopiedGraph() throws Exception {
        var sum = new AtomicInteger();
        var original = LiteralArgumentBuilder.<Integer>literal("probe")
                .then(LiteralArgumentBuilder.<Integer>literal("end").executes(context -> { sum.addAndGet(context.getSource()); return 1; })).build();
        var fork = LiteralArgumentBuilder.<Integer>literal("again").fork(original, context -> List.of(10, 20)).build();
        original.addChild(fork);
        var copy = NativeCommandTree.copy(original);
        assertNotSame(original, copy);
        assertSame(copy, copy.getChild("again").getRedirect());
        assertSame(original, original.getChild("again").getRedirect());
        var dispatcher = new CommandDispatcher<Integer>(); dispatcher.getRoot().addChild(copy);
        assertEquals(2, dispatcher.execute("probe again end", 0)); assertEquals(30, sum.get());
        var rootRedirect = LiteralArgumentBuilder.<Integer>literal("global").redirect(dispatcher.getRoot()).build();
        assertSame(dispatcher.getRoot(), NativeCommandTree.copy(rootRedirect).getRedirect());
    }

    @Test void rebuildPreservesSharedTargetsAndRebindsRunToTheNewRoot() throws Exception {
        var before = new CommandDispatcher<Integer>();
        var execute = before.register(LiteralArgumentBuilder.<Integer>literal("execute")
                .then(LiteralArgumentBuilder.<Integer>literal("run").redirect(before.getRoot())));
        before.register(LiteralArgumentBuilder.<Integer>literal("alias").redirect(execute));
        var after = new CommandDispatcher<Integer>();
        var graph = new NativeCommandTree.Rebuild<>(before.getRoot(), after.getRoot());
        after.getRoot().addChild(graph.copy(before.getRoot().getChild("alias")));
        after.getRoot().addChild(graph.copy(execute));
        after.register(LiteralArgumentBuilder.<Integer>literal("plugin").executes(c -> 42));
        assertSame(after.getRoot().getChild("execute"), after.getRoot().getChild("alias").getRedirect());
        assertSame(before.getRoot(), execute.getChild("run").getRedirect());
        assertEquals(42, after.execute("alias run plugin", 0));
    }

    @Test void namespacedRedirectKeepsItsVanillaTargetWhenPluginShadowsTheCommand() throws Exception {
        var before = new CommandDispatcher<Integer>();
        var teleport = before.register(LiteralArgumentBuilder.<Integer>literal("teleport")
                .then(LiteralArgumentBuilder.<Integer>literal("here").executes(c -> 1)));
        var tp = before.register(LiteralArgumentBuilder.<Integer>literal("tp").redirect(teleport));
        var after = new CommandDispatcher<Integer>();
        var graph = new NativeCommandTree.Rebuild<>(before.getRoot(), after.getRoot());
        graph.registerLabel(teleport, "minecraft:teleport");
        after.getRoot().addChild(graph.copy(tp));
        after.register(LiteralArgumentBuilder.<Integer>literal("teleport").executes(c -> 2));
        after.getRoot().addChild(graph.copy(teleport));
        assertSame(after.getRoot().getChild("minecraft:teleport"), after.getRoot().getChild("tp").getRedirect());
        assertEquals(1, after.execute("tp here", 0));
        assertEquals(2, after.execute("teleport", 0));
    }

    @Test void invalidCustomNativeTypesFailWithoutRecursionOverflow() {
        var cyclic = new CustomArgumentType<String, String>() {
            @Override public String parse(StringReader reader) { return reader.readUnquotedString(); }
            @Override public ArgumentType<String> getNativeType() { return this; }
        };
        assertThrows(IllegalArgumentException.class, () -> ClientCommandArgumentSerialization.nativeType(cyclic));
        var absent = new CustomArgumentType<String, String>() {
            @Override public String parse(StringReader reader) { return reader.readUnquotedString(); }
            @Override public ArgumentType<String> getNativeType() { return null; }
        };
        assertThrows(IllegalArgumentException.class, () -> ClientCommandArgumentSerialization.nativeType(absent));
    }
}
