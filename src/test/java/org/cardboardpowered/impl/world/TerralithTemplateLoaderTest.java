package org.cardboardpowered.impl.world;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TerralithTemplateLoaderTest {
    @Test
    void onlyTerralithOnForkJoinWorkersNeedsIsolation() throws Exception {
        assertFalse(TerralithTemplateLoader.shouldIsolate("terralith"));
        try (var workers = new ForkJoinPool(1)) {
            workers.submit(() -> {
                assertFalse(TerralithTemplateLoader.shouldIsolate("minecraft"));
                assertFalse(TerralithTemplateLoader.shouldIsolate("terralith_other"));
                assertTrue(TerralithTemplateLoader.shouldIsolate("terralith"));
                TerralithTemplateLoader.load(() -> {
                    assertFalse(ForkJoinTask.inForkJoinPool());
                    assertFalse(TerralithTemplateLoader.shouldIsolate("terralith"));
                    return null;
                });
            }).get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void queuedStructureCannotReenterTheSameBinDuringConversion() throws Exception {
        // "Aa" and "BB" share a hash. Joining a CompletableFuture directly on the
        // sole worker can run the queued BB operation while Aa is being computed.
        var cache = new ConcurrentHashMap<String, String>();
        var conversion = new CompletableFuture<String>();
        var loading = new CompletableFuture<Void>();
        try (var workers = new ForkJoinPool(1)) {
            var other = workers.submit(() -> {
                var queued = CompletableFuture.supplyAsync(() -> cache.computeIfAbsent("BB", key -> key), workers);
                assertEquals("Aa", TerralithTemplateLoader.load(() -> cache.computeIfAbsent("Aa", key -> {
                    loading.complete(null);
                    return conversion.orTimeout(5, TimeUnit.SECONDS).join();
                })));
                assertFalse(queued.isDone());
                return queued;
            });
            loading.get(5, TimeUnit.SECONDS);
            conversion.complete("Aa");
            assertEquals("BB", other.get(5, TimeUnit.SECONDS).get(5, TimeUnit.SECONDS));
            assertEquals(2, cache.size());
        } finally {
            conversion.cancel(false);
        }
    }

    @Test
    void concurrentMissesShareOneVanillaResultAndRespectReload() throws Exception {
        var cache = new ConcurrentHashMap<String, Optional<String>>();
        var calls = new AtomicInteger();
        try (var workers = new ForkJoinPool(4)) {
            var requests = IntStream.range(0, 20).mapToObj(index -> workers.submit(() ->
                TerralithTemplateLoader.load(() -> cache.computeIfAbsent("village", key -> {
                    calls.incrementAndGet();
                    return Optional.empty();
                })))).toList();
            for (var request : requests) assertTrue(request.get(5, TimeUnit.SECONDS).isEmpty());
            assertEquals(1, calls.get());
            cache.clear();
            assertEquals(Optional.of("new"), TerralithTemplateLoader.load(() ->
                cache.computeIfAbsent("village", key -> Optional.of("new"))));
        }
    }

    @Test
    void propagatesFailuresAndPreservesInterrupts() throws Exception {
        var failure = new IllegalStateException("invalid template");
        assertSame(failure, assertThrows(IllegalStateException.class, () ->
            TerralithTemplateLoader.load(() -> { throw failure; })));
        var error = new AssertionError("template error");
        assertSame(error, assertThrows(AssertionError.class, () ->
            TerralithTemplateLoader.load(() -> { throw error; })));
        try (var workers = new ForkJoinPool(1)) {
            workers.submit(() -> {
                Thread.currentThread().interrupt();
                assertEquals("loaded", TerralithTemplateLoader.load(() -> "loaded"));
                assertTrue(Thread.interrupted());
            }).get(5, TimeUnit.SECONDS);
        }
    }
}
