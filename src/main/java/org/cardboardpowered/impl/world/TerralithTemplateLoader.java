package org.cardboardpowered.impl.world;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Keeps a cold Terralith template conversion out of the chunk generator's fork/join pool. */
public final class TerralithTemplateLoader {
    private TerralithTemplateLoader() {}

    public static boolean shouldIsolate(String namespace) {
        return "terralith".equals(namespace) && ForkJoinTask.inForkJoinPool();
    }

    private static final class Loader {
        // No thread until the first miss. Release it after a burst of world generation.
        static final ThreadPoolExecutor EXECUTOR = new ThreadPoolExecutor(0, 1, 10, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), Thread.ofPlatform().daemon(true).name("Cardboard Terralith templates").factory());
    }

    public static <T> T load(Supplier<T> lookup) {
        // DataFixerUpper can join a CompletableFuture under computeIfAbsent. On a
        // ForkJoinWorkerThread that join can run another structure start and enter
        // the same map recursively. Submit the whole lookup before taking the bin
        // lock. FutureTask.get does not help execute queued chunk generation tasks.
        var result = Loader.EXECUTOR.submit(lookup::get);
        boolean interrupted = false;
        try {
            for (;;) {
                try {
                    return result.get();
                } catch (InterruptedException ignored) {
                    // Finish the synchronous cache operation before returning to the caller.
                    interrupted = true;
                }
            }
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof RuntimeException runtime) throw runtime;
            if (failure.getCause() instanceof Error error) throw error;
            throw new IllegalStateException(failure.getCause());
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
