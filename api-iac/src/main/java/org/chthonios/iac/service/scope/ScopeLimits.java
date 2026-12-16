package org.chthonios.iac.service.scope;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Starting budgets from ScopeBenchmarkTest. See docs/iac/resource-scope.md.
 * Capture charges subscribed changes and rebuild work. Retention bounds both the original
 * images and the whole transactions waiting for replay per generation. */
@Component
@ConfigurationProperties("chthonios.service.iac.scope")
public final class ScopeLimits {
    private int depth = 8;
    private int input = 16;
    private int closure = 128;
    private int fanOut = 32;
    private int bucket = 64;
    private int work = 4096;
    private int capture = 4096;
    private int page = 128;
    private int retention = 512;

    private static int positive(int value) {
        if (value < 1) throw new IllegalArgumentException("Scope limits must be positive");
        return value;
    }

    public int getDepth() { return depth; }
    public void setDepth(int value) { depth = positive(value); }

    public int getInput() { return input; }
    public void setInput(int value) { input = positive(value); }

    public int getClosure() { return closure; }
    public void setClosure(int value) { closure = positive(value); }

    public int getFanOut() { return fanOut; }
    public void setFanOut(int value) { fanOut = positive(value); }

    public int getBucket() { return bucket; }
    public void setBucket(int value) { bucket = positive(value); }

    public int getWork() { return work; }
    public void setWork(int value) { work = positive(value); }

    public int getCapture() { return capture; }
    public void setCapture(int value) { capture = positive(value); }

    public int getPage() { return page; }
    public void setPage(int value) { page = positive(value); }

    public int getRetention() { return retention; }
    public void setRetention(int value) { retention = positive(value); }
}
