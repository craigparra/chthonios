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
    /** Sets how many scopes deep a definition may reach. */
    public void setDepth(int value) { depth = positive(value); }

    public int getInput() { return input; }
    /** Sets how many inputs an operation may have. */
    public void setInput(int value) { input = positive(value); }

    public int getClosure() { return closure; }
    /** Sets how many scopes one traversal may reach. */
    public void setClosure(int value) { closure = positive(value); }

    public int getFanOut() { return fanOut; }
    /** Sets how many scopes or builds one change may affect. */
    public void setFanOut(int value) { fanOut = positive(value); }

    public int getBucket() { return bucket; }
    /** Sets the largest number of entries that may share an index key. */
    public void setBucket(int value) { bucket = positive(value); }

    public int getWork() { return work; }
    /** Sets how much work one operation may do. */
    public void setWork(int value) { work = positive(value); }

    public int getCapture() { return capture; }
    /** Sets how many changes may be captured for one build. */
    public void setCapture(int value) { capture = positive(value); }

    public int getPage() { return page; }
    /** Sets the largest page size. */
    public void setPage(int value) { page = positive(value); }

    public int getRetention() { return retention; }
    /** Sets how long records are kept. */
    public void setRetention(int value) { retention = positive(value); }
}
