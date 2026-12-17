package org.chthonios.core.bus;

import com.sun.istack.ByteArrayDataSource;
import jakarta.activation.DataHandler;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.attachment.AttachmentMessage;
import org.chthonios.core.lang.MimeUtils;
import org.chthonios.core.sdk.Attachments;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.bus.Headers.ATTACHMENTS_ID;
import static org.chthonios.core.bus.Headers.CORRELATION_ID;
import static org.chthonios.core.conf.Components.ATTACHMENTS_PROCESSOR;

/**
 * <p>Processor that locates attachments by id (x-chth-attachments-id) in the
 * distributed attachments cache, and includes them on the local Apache Camel exchange -
 * noting that Apache Camel does not support serialising attachments across remote
 * protocols.</p>
 *
 * @since 1.0.0
 */
@Component(value = ATTACHMENTS_PROCESSOR)
public class AttachmentsProcessor implements Processor {
    private Attachments attachments = new Attachments();

    /**
     * Returns the {@link Attachments} SDK client used to interact with the distributed cache.
     *
     * @return The attachments SDK client
     */
    public Attachments getAttachments() {
        return attachments;
    }

    /**
     * Sets the {@link Attachments} SDK client.
     *
     * @param attachments The attachments SDK client to inject
     */
    @Autowired
    public void setAttachments(Attachments attachments) {
        this.attachments = attachments;
    }

    /**
     * Resolves a supplied group once and attaches every remaining file without
     * removing any from the cache. An absent reference leaves the exchange unchanged.
     *
     * @param exchange The Camel exchange with an optional attachment identifier header
     * @throws IllegalArgumentException If a reference is invalid, empty, expired or unsafe
     * @throws Exception If the cache lookup fails
     */
    @Override
    public void process(Exchange exchange) throws Exception {
        Object reference = exchange.getIn().getHeader(ATTACHMENTS_ID);
        if (reference == null) return;
        if (!(reference instanceof String id) || id.isBlank()) {
            throw new IllegalArgumentException("Invalid attachment reference");
        }

        String correlationId = exchange.getIn().getHeader(CORRELATION_ID, String.class);
        Map<String, byte[]> files = attachments.get(id, correlationId).getBody();
        validate(files);
        AttachmentMessage message = exchange.getIn(AttachmentMessage.class);
        files.forEach((name, bytes) -> message.addAttachment(name,
                new DataHandler(new ByteArrayDataSource(bytes, MimeUtils.getMimeType(name)))));
    }

    private static void validate(Map<String, byte[]> files) {
        if (files == null || files.isEmpty() || files.size() > Attachments.MAX_FILES) {
            throw new IllegalArgumentException("Invalid attachment group");
        }
        long total = 0;
        for (var file : files.entrySet()) {
            String name = file.getKey();
            if (name == null || name.isBlank() || name.equals(".") || name.equals("..")
                    || name.contains("/") || name.contains("\\") || name.contains(":")
                    || name.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Unsafe attachment filename");
            }
            byte[] content = file.getValue();
            if (content == null) throw new IllegalArgumentException("Invalid attachment content");
            total += content.length;
            if (total > Attachments.MAX_TOTAL_BYTES) throw new IllegalArgumentException("Attachment group too large");
        }
    }
}
