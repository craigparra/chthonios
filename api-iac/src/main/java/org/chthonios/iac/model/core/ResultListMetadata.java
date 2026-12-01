package org.chthonios.iac.model.core;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/**
 * Metadata for paginated result lists. Extends {@link ResourceMetadata} but suppresses the
 * inherited {@code namespace}, {@code name}, {@code labels}, and {@code annotations} fields from
 * JSON serialisation. Carries the page count, offset, total size, and a {@code continue} flag
 * indicating whether more results are available.
 *
 * @since 1.0.0
 */
@JsonIgnoreProperties(value = {"namespace", "name", "labels", "annotations"})
public class ResultListMetadata extends ResourceMetadata {

    /** Suppressed from serialisation. */
    @JsonIgnore
    public String namespace;
    /** Suppressed from serialisation. */
    @JsonIgnore
    public String name;
    /** Suppressed from serialisation. */
    @JsonIgnore
    public Map<String, String> labels;
    /** Suppressed from serialisation. */
    @JsonIgnore
    public Map<String, String> annotations;
    /** The number of items in this page. */
    public int count;
    /** The zero-based offset of this page from the beginning of the full result set. */
    public int offset;
    /** The total number of items in the full result set. */
    public int size;
    /** {@code true} when there are more pages available beyond this one. */
    @JsonProperty("continue")
    public boolean cont;

    /**
     * Default no-arg constructor for deserialisation.
     */
    public ResultListMetadata() {
    }

    /**
     * Constructs a {@code ResultListMetadata} for a page, automatically computing the
     * {@code continue} flag from the offset and size.
     *
     * @param size   the number of items in this page
     * @param offset the zero-based page offset
     * @param count  the total number of items in the full result set
     */
    public ResultListMetadata(int size, int offset, int count) {
        super("", "");
        this.size = size;
        this.offset = offset;
        this.count = count;
        this.cont = offset + size < count;
    }

    /**
     * Returns the number of items in this page.
     *
     * @return the page item count
     */
    public int getCount() {
        return count;
    }

    /**
     * Sets the number of items in this page.
     *
     * @param count the page item count to set
     */
    public void setCount(int count) {
        this.count = count;
    }

    /**
     * Returns the zero-based page offset.
     *
     * @return the offset
     */
    public int getOffset() {
        return offset;
    }

    /**
     * Sets the zero-based page offset.
     *
     * @param offset the offset to set
     */
    public void setOffset(int offset) {
        this.offset = offset;
    }

    /**
     * Returns the total number of items in the full result set.
     *
     * @return the total size
     */
    public int getSize() {
        return size;
    }

    /**
     * Sets the total number of items in the full result set.
     *
     * @param size the total size to set
     */
    public void setSize(int size) {
        this.size = size;
    }

    /**
     * Returns {@code true} when more result pages are available.
     *
     * @return {@code true} if more results are available
     */
    @JsonProperty("continue")
    public boolean isContinue() {
        return cont;
    }

    /**
     * Sets the continuation flag.
     *
     * @param cont {@code true} if more result pages are available
     */
    public void setContinue(boolean cont) {
        this.cont = cont;
    }

    @Override
    public String toString() {
        return "ResourceListMetadata{" +
                "count=" + count +
                ", offset=" + offset +
                ", size=" + size +
                ", continue=" + cont +
                '}';
    }
}
