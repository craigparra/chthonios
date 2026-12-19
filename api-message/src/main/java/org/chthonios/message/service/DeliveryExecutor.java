package org.chthonios.message.service;

import jakarta.annotation.PreDestroy;
import org.chthonios.core.model.message.DeliveryReport;
import org.chthonios.core.model.message.DeliveryResult;
import org.chthonios.message.conf.MessageSettings;
import org.chthonios.message.spi.DeliveryOutcome;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.regex.Pattern;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

/** Replica-wide admission and FIFO dispatch. Only provider execution occurs outside the state lock. */
@Component
public final class DeliveryExecutor implements AutoCloseable {
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}");
    private final MessageSettings limits;
    private final ThreadPoolExecutor workers;
    private int plans;
    private int outstanding;
    private int expiredWorkers;

    /** Creates the executor with a fixed number of workers. */
    public DeliveryExecutor(MessageSettings limits) {
        this.limits = limits;
        workers = new ThreadPoolExecutor(limits.concurrency(), limits.concurrency(), 0, MILLISECONDS,
                new LinkedBlockingQueue<>(limits.maxOutstanding()),
                Thread.ofPlatform().daemon().name("message-delivery-", 1).inheritInheritableThreadLocals(false).factory());
    }

    /** Reports that the service has no room for another message. */
    public static final class Refused extends RuntimeException {
        private Refused() { super("Message gateway unavailable"); }
    }

    /**
     * Runs every delivery in a plan and waits for the results, up to the time limit. Refuses a plan that does not fit.
     */
    public synchronized DeliveryReport execute(DeliveryPlan plan) {
        int size = plan.units().size();
        if (workers.isShutdown() || Thread.currentThread().isInterrupted() || plans == limits.maxPlans()
                || expiredWorkers == limits.concurrency() || size > limits.maxOutstanding() - outstanding) {
            throw new Refused();
        }
        long deadline = System.nanoTime() + MILLISECONDS.toNanos(limits.dispatchTimeoutMs());
        var tasks = plan.units().stream().map(unit -> new Task(unit, deadline)).toList();
        plans++;
        outstanding += size;
        try {
            // Queue capacity is reserved for every task. Shutdown cannot race submission.
            for (Task task : tasks) task.future = workers.submit(task);
            await(tasks);
            var results = tasks.stream().map(task -> task.result).toList();
            return new DeliveryReport(results.stream().allMatch(r -> "accepted".equals(r.status())), results);
        } finally {
            plans--;
        }
    }

    // One caller monitors its own plan. A start or finish changes the next deadline.
    private void await(List<Task> tasks) {
        try {
            while (true) {
                long wait = Long.MAX_VALUE;
                long now = System.nanoTime();
                for (var task : tasks) {
                    if (task.result != null) continue;
                    long remaining = task.deadline - now;
                    if (remaining <= 0) task.cancel("timeout");
                    else wait = Math.min(wait, remaining);
                }
                if (wait == Long.MAX_VALUE) return;
                NANOSECONDS.timedWait(this, wait);
            }
        } catch (InterruptedException interrupted) {
            for (var task : tasks) task.cancel("cancelled");
            Thread.currentThread().interrupt();
        }
    }

    private final class Task implements Runnable {
        private final DeliveryPlan.Unit unit;
        private long deadline;
        private Future<?> future;
        private boolean started;
        private DeliveryResult result;

        Task(DeliveryPlan.Unit unit, long deadline) {
            this.unit = unit;
            this.deadline = deadline;
        }

        @Override public void run() {
            synchronized (DeliveryExecutor.this) {
                if (result != null) return;
                long now = System.nanoTime();
                if (deadline - now <= 0) {
                    result = failure("failed", "timeout");
                    outstanding--;
                    DeliveryExecutor.this.notifyAll();
                    return;
                }
                started = true;
                deadline = now + Math.min(deadline - now, MILLISECONDS.toNanos(limits.unitTimeoutMs()));
                DeliveryExecutor.this.notifyAll();
            }

            // submit captures worker failures. Even an exceptional exit must settle the unit.
            DeliveryOutcome outcome = null;
            try {
                outcome = unit.delivery().execute();
            } finally {
                synchronized (DeliveryExecutor.this) {
                    outstanding--;
                    if (result != null) {
                        expiredWorkers--;
                    } else {
                        result = deadline - System.nanoTime() <= 0 ? failure("unknown", "timeout") : report(outcome);
                    }
                    DeliveryExecutor.this.notifyAll();
                }
            }
        }

        /** Stops a delivery. Its result is {@code unknown} if it had started and {@code failed} if not. */
        void cancel(String reason) {
            if (result != null) return;
            result = failure(started ? "unknown" : "failed", reason);
            future.cancel(true);
            // An interrupted provider can continue sending. Only its finally block frees its slot.
            if (started) {
                expiredWorkers++;
            } else {
                workers.purge();
                outstanding--;
            }
        }

        private DeliveryResult report(DeliveryOutcome outcome) {
            if (outcome == null) return failure("unknown", "unconfirmed");
            if ("failed".equals(outcome.status())) return failure("failed", "rejected");
            if (!"accepted".equals(outcome.status())) return failure("unknown", "unconfirmed");
            String reference = outcome.reference();
            return new DeliveryResult(unit.ordinal(), unit.transport(), unit.provider(), unit.target(), "accepted",
                    reference != null && REFERENCE.matcher(reference).matches() ? reference : null, null);
        }

        private DeliveryResult failure(String status, String error) {
            return new DeliveryResult(unit.ordinal(), unit.transport(), unit.provider(), unit.target(), status, null, error);
        }
    }

    @PreDestroy
    @Override public void close() {
        synchronized (this) {
            workers.shutdown();
        }
        try {
            if (!workers.awaitTermination(limits.dispatchTimeoutMs(), MILLISECONDS)) workers.shutdownNow();
        } catch (InterruptedException interrupted) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
