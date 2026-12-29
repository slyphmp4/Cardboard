package io.papermc.paper.adventure.providers;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.event.ClickCallback;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PendingClickTest {
    private static final class Manager extends ClickCallbackProviderImpl.CallbackManager<Runnable, String> {
        @Override void doRunCallback(Audience audience, Key key, Tag tag) {
            throw new AssertionError("Unexpected packet dispatch");
        }
    }

    @Test void asynchronousRegistrationCanBeConsumedBeforeNextNetworkTick() {
        var manager = new Manager();
        var calls = new AtomicInteger();
        var once = ClickCallback.Options.builder().uses(1).build();
        manager.handleQueue(1);
        CompletableFuture.runAsync(() -> manager.addCallback("dialog", calls::incrementAndGet, once)).join();
        manager.tryConsumeCallback("dialog", Runnable::run);
        assertEquals(1, calls.get());
        manager.handleQueue(2);
        manager.tryConsumeCallback("dialog", Runnable::run);
        assertEquals(1, calls.get());
    }

    @Test void stopDropsPendingAndActiveCallbacks() {
        var manager = new Manager();
        var calls = new AtomicInteger();
        var once = ClickCallback.Options.builder().uses(1).build();
        manager.addCallback("active", calls::incrementAndGet, once);
        manager.handleQueue(1);
        manager.addCallback("pending", calls::incrementAndGet, once);
        manager.clear();
        manager.tryConsumeCallback("pending", Runnable::run);
        manager.tryConsumeCallback("active", Runnable::run);
        assertEquals(0, calls.get());
    }
}
