package org.chthonios.http.bus;

import org.chthonios.core.model.HttpFailure;
import org.chthonios.core.model.HttpRequestContext;
import org.chthonios.core.model.HttpResponseContext;
import org.chthonios.http.conf.AdapterDefinition;

import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** One admission budget for direct calls, split items and caller-runs overflow. */
final class AdapterExecution implements AutoCloseable {
    private static final HttpResponseContext CAPACITY = new HttpResponseContext(null, Map.of(), null, null, null,
            new HttpFailure("CAPACITY", "HTTP adapter capacity unavailable"));

    private final AdapterDefinition adapter;
    private final BackendHttp backend;
    private final Semaphore permits;
    private final ExecutorService workers;
    private final ScopedValue<Long> deadline = ScopedValue.newInstance();
    private final ScopedValue<ArrayBlockingQueue<Runnable>> overflow = ScopedValue.newInstance();
    private int outstanding;

    AdapterExecution(AdapterDefinition adapter, BackendHttp backend) {
        this.adapter = adapter;
        this.backend = backend;
        var limits = adapter.limits();
        int concurrency = limits.maxConcurrency();
        permits = new Semaphore(concurrency, true);
        workers = new ThreadPoolExecutor(concurrency, concurrency, 0, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(limits.maxBatchSize()),
                Thread.ofPlatform().name("bus-http-" + adapter.name() + "-", 0).factory(),
                (task, pool) -> runOnCaller(task)) {
            @Override public void execute(Runnable task) {
                // Camel submits the split, then submits each item from that split. Include both waits.
                long expires = admissionDeadline();
                super.execute(() -> ScopedValue.where(deadline, expires).run(task));
            }
        };
    }

    /** Returns the adapter's workers. */
    ExecutorService executor() { return workers; }

    private long admissionDeadline() {
        return deadline.orElse(System.nanoTime() + adapter.limits().capacityTimeout().toNanos());
    }

    /** Runs one request when the adapter has room. Returns a capacity failure if none appears in time. */
    HttpResponseContext execute(HttpRequestContext request) {
        if (!enter()) return CAPACITY;
        try {
            long expires = admissionDeadline();
            long remaining = expires - System.nanoTime();
            if (remaining <= 0 || !permits.tryAcquire(remaining, TimeUnit.NANOSECONDS)) return CAPACITY;
            try {
                if (workers.isShutdown() || expires - System.nanoTime() <= 0) return CAPACITY;
                return backend.execute(adapter, request);
            } finally {
                permits.release();
            }
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return CAPACITY;
        } finally {
            leave();
        }
    }

    // CallerRunsPolicy silently drops submissions after shutdown. Camel needs an explicit rejection.
    private void runOnCaller(Runnable task) {
        if (!enter()) throw new RejectedExecutionException("HTTP adapter stopped");
        try {
            // Camel schedules an item and the next split step from the current one.
            // Drain that pair iteratively to keep a large saturated batch off the call stack.
            if (overflow.isBound()) {
                if (!overflow.get().offer(task)) task.run();
            } else {
                var pending = new ArrayBlockingQueue<Runnable>(2);
                pending.add(task);
                ScopedValue.where(overflow, pending).run(() -> {
                    while (!pending.isEmpty()) pending.remove().run();
                });
            }
        } finally {
            leave();
        }
    }

    private synchronized boolean enter() {
        if (workers.isShutdown()) return false;
        outstanding++;
        return true;
    }

    private synchronized void leave() {
        if (--outstanding == 0) notifyAll();
    }

    @Override public void close() {
        workers.shutdown();
        backend.close();
        // Drain even if shutdown is interrupted. shutdownNow would abandon queued split callbacks.
        boolean interrupted = false;
        for (;;) {
            try {
                if (!workers.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS)) continue;
                synchronized (this) {
                    while (outstanding != 0) wait();
                }
                break;
            } catch (InterruptedException cancelled) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
