package org.chthonios.inbox.stream;

import jakarta.servlet.ServletOutputStream;
import jakarta.servlet.WriteListener;
import org.chthonios.core.lang.ThreadLocalState;
import org.chthonios.core.model.inbox.InboxView;
import org.chthonios.inbox.conf.InboxDatabase.StreamQueries;
import org.chthonios.inbox.store.InboxKey;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import static org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event;

/** One reader and one writer per connection. Only the reader holds a snapshot transaction. */
public final class InboxSubscription {
    private static final long POLL_MS = 250;

    /** The buffer size and timing of a stream. */
    public record Limits(int buffer, long heartbeatMs, long writeTimeoutMs) {
        /** Requires every limit to be positive. */
        public Limits {
            if (buffer < 1 || heartbeatMs < 1 || writeTimeoutMs < 1)
                throw new IllegalArgumentException("Invalid inbox stream limits");
        }
    }

    private sealed interface Pending {}
    private record Item(InboxView view) implements Pending {}
    private record Completion(String id) implements Pending {}
    private record Live(InboxFeed.Change change) implements Pending {}
    private record Reset() implements Pending {}

    private final InboxFeed feed;
    private final InboxKey key;
    private final String viewer;
    private final Limits limits;
    private final Runnable authorize;
    private final ArrayBlockingQueue<Pending> queue;
    private final SseEmitter emitter = new SseEmitter(0L);
    private final StreamQueries reads = new StreamQueries();
    private final StreamQueries writes = new StreamQueries();
    private final Thread reader;
    private final Thread writer;
    private volatile boolean stopped;
    private Output output;

    /** Creates a subscription that starts after a cursor. */
    public InboxSubscription(InboxFeed feed, InboxKey key, String viewer, String after, Limits limits,
                             Runnable authorize, String correlation) {
        this.feed = feed;
        this.key = key;
        this.viewer = viewer;
        this.limits = limits;
        this.authorize = authorize;
        queue = new ArrayBlockingQueue<>(limits.buffer());
        reader = Thread.ofVirtual().unstarted(() -> {
            ThreadLocalState.putCorrelationId(correlation);
            reads.run(() -> read(after));
        });
        writer = Thread.ofVirtual().unstarted(() -> {
            ThreadLocalState.putCorrelationId(correlation);
            writes.run(this::write);
        });
        emitter.onCompletion(this::stop);
        emitter.onTimeout(this::stop);
        emitter.onError(error -> stop());
    }

    /** Returns the emitter that the web server writes to. */
    public SseEmitter emitter() { return emitter; }

    /** Wraps the client's output so that writes have a time limit. */
    public ServletOutputStream output(ServletOutputStream socket) {
        output = new Output(socket);
        return output;
    }

    /** Starts reading events and writing them to the client. */
    public void start() {
        writer.start();
        reader.start();
    }

    private void stop() {
        synchronized (this) {
            if (stopped) return;
            stopped = true;
        }
        if (Thread.currentThread() != reader) reads.cancel(reader);
        if (Thread.currentThread() != writer) writes.cancel(writer);
        queue.clear();
    }

    private void check() {
        if (stopped) throw new CancellationException();
        authorize.run();
        if (stopped) throw new CancellationException();
    }

    private void offer(Pending item) {
        try {
            if (stopped || !queue.offer(item, limits.writeTimeoutMs(), TimeUnit.MILLISECONDS))
                throw new CancellationException();
        } catch (InterruptedException stopped) {
            throw new CancellationException();
        }
    }

    private void read(String after) {
        try {
            produce(after);
        } catch (InboxFeed.ResetRequired gap) {
            queue.clear();
            queue.offer(new Reset());
        } catch (RuntimeException | InterruptedException ended) {
            stop();
        }
    }

    private void produce(String after) throws InterruptedException {
        check();
        if (after == null) {
            after = feed.snapshot(key, viewer, view -> offer(new Item(view)), this::check);
            offer(new Completion(after));
        }
        while (!stopped) {
            check();
            var page = feed.replay(key, viewer, after, Math.min(100, limits.buffer()));
            for (var change : page.changes()) offer(new Live(change));
            if (after.equals(page.next())) Thread.sleep(POLL_MS);
            after = page.next();
        }
    }

    private void write() {
        try {
            send(null); // Flush the live-only boundary even if the inbox is quiet.
            while (!stopped) {
                var pending = next();
                send(pending);
                if (pending instanceof Reset) break;
            }
        } catch (IOException | InterruptedException | RuntimeException ended) {
            // Close without reflecting request, token, database or converter failures.
        } finally {
            stop();
            try {
                emitter.complete();
            } catch (RuntimeException detached) {
                // The container already closed the response.
            }
        }
    }

    // Keep checking grants even when a page is blocked and the next heartbeat is far away.
    private Pending next() throws InterruptedException {
        long remaining = TimeUnit.MILLISECONDS.toNanos(limits.heartbeatMs());
        long deadline = System.nanoTime() + remaining;
        while (remaining > 0) {
            var pending = queue.poll(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(POLL_MS)), TimeUnit.NANOSECONDS);
            if (pending != null) return pending;
            check();
            remaining = deadline - System.nanoTime();
        }
        return null;
    }

    private void send(Pending pending) throws IOException {
        output.begin();
        check();
        try {
            switch (pending) {
                case null -> emitter.send(event().comment("heartbeat"));
                case Item(var view) -> {
                    if (output.visible(view)) emitter.send(event().name("snapshot.item").data(view));
                }
                case Completion(var id) -> {
                    feed.validate(key, viewer, id);
                    check();
                    emitter.send(event().name("snapshot.complete").id(id).data("{}"));
                }
                case Live(var change) -> {
                    var visible = feed.revalidate(key, viewer, change);
                    if (visible.isEmpty()) return;
                    var current = visible.get();
                    check();
                    if (output.visible(current.view()))
                        emitter.send(event().name(current.type()).id(current.id()).data(current));
                }
                case Reset reset -> emitter.send(event().name("reset").data("{}"));
            }
        } catch (InboxFeed.ResetRequired gap) {
            check();
            emitter.send(event().name("reset").data("{}"));
            stop();
        }
    }

    // SseEmitter's timeout is for the entire request. A Servlet write listener instead lets us
    // bound a single event (including multiple converter writes) without blocking a container thread.
    private final class Output extends ServletOutputStream implements WriteListener {
        private final ServletOutputStream socket;
        private final Semaphore writable = new Semaphore(0);
        private long deadline;
        private InboxView sending;

        Output(ServletOutputStream socket) {
            this.socket = socket;
            socket.setWriteListener(this);
        }

        @Override public void onWritePossible() { writable.release(); }
        @Override public void onError(Throwable failure) { stop(); }
        @Override public boolean isReady() { return socket.isReady(); }
        @Override public void setWriteListener(WriteListener listener) { throw new IllegalStateException(); }

        /** Returns whether a message is still active as it is sent. */
        boolean visible(InboxView view) {
            sending = view;
            return view == null || feed.active(view);
        }

        /** Starts the time limit of one write. */
        void begin() {
            sending = null;
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(limits.writeTimeoutMs());
            await();
        }

        private void await() {
            try {
                while (!socket.isReady()) {
                    long remaining = deadline - System.nanoTime();
                    if (stopped || remaining <= 0) throw new CancellationException();
                    writable.tryAcquire(Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(POLL_MS)), TimeUnit.NANOSECONDS);
                    check();
                }
                // The SSE prefix and JSON may be separate writes. Never finish a frame that expired mid-send.
                if (stopped || System.nanoTime() >= deadline || sending != null && !feed.active(sending))
                    throw new CancellationException();
            } catch (InterruptedException ended) {
                throw new CancellationException();
            }
        }

        @Override public void write(int value) throws IOException {
            await();
            socket.write(value);
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            await();
            socket.write(bytes, offset, length);
        }

        @Override public void flush() throws IOException {
            if (stopped) return;
            await();
            socket.flush();
        }
    }
}
