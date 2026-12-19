package org.chthonios.user.profile;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The service-wide limit on calls to directory sources and link providers made for profile sections and recipient
 * addresses. At most {@code concurrency} calls run at once; a call that cannot start within {@code timeout} is
 * {@link Status#BUSY}, and one still running after {@code timeout} is cancelled and {@link Status#TIMEOUT}. A call's
 * exception is handed back, never logged.
 */
@Component
public class SectionLimiter {
    static final String CONCURRENCY = "${chthonios.service.user.profile.concurrency:8}";
    static final String TIMEOUT = "${chthonios.service.user.profile.timeout:PT5S}";

    /** How a limited call ended. */
    public enum Status { OK, BUSY, TIMEOUT, INTERRUPTED, FAILED }

    /** A call's outcome: its value when {@link Status#OK}, its exception when {@link Status#FAILED}. */
    public record Result<T>(Status status, T value, Throwable failure) {
        @Override public String toString() { return "Result[status=" + status + "]"; }
    }

    private final Semaphore permits;
    private final int concurrency;
    private final Duration timeout;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    /** Creates the limiter from the configured concurrency and timeout. */
    @Autowired
    public SectionLimiter(@Value(CONCURRENCY) int concurrency, @Value(TIMEOUT) String timeout) {
        this(concurrency, Duration.parse(timeout));
    }

    /** Creates the limiter. The concurrency and timeout must be positive. */
    public SectionLimiter(int concurrency, Duration timeout) {
        if (concurrency < 1) throw new IllegalArgumentException("Invalid profile concurrency");
        if (timeout == null || !timeout.isPositive()) throw new IllegalArgumentException("Invalid profile timeout");
        this.permits = new Semaphore(concurrency);
        this.concurrency = concurrency;
        this.timeout = timeout;
    }

    /** Calls allowed at once. */
    public int concurrency() { return concurrency; }

    /** Stops the workers. */
    @PreDestroy
    public void close() {
        executor.shutdownNow();
    }

    /**
     * Runs the work within the limit. If the calling thread is interrupted, the work is cancelled, the thread's
     * interrupt flag is set again and the result is {@link Status#INTERRUPTED}.
     */
    public <T> Result<T> call(Callable<T> work) {
        try {
            if (!permits.tryAcquire(timeout.toNanos(), TimeUnit.NANOSECONDS)) return new Result<>(Status.BUSY, null, null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result<>(Status.INTERRUPTED, null, null);
        }
        try {
            var running = executor.submit(work);
            try {
                return new Result<>(Status.OK, running.get(timeout.toNanos(), TimeUnit.NANOSECONDS), null);
            } catch (TimeoutException e) {
                running.cancel(true);
                return new Result<>(Status.TIMEOUT, null, null);
            } catch (InterruptedException e) {
                running.cancel(true);
                Thread.currentThread().interrupt();
                return new Result<>(Status.INTERRUPTED, null, null);
            } catch (ExecutionException e) {
                return new Result<>(Status.FAILED, null, e.getCause());
            }
        } finally {
            permits.release();
        }
    }
}
