package org.chthonios.core.bus;

import com.sun.istack.ByteArrayDataSource;
import org.chthonios.core.lang.MimeUtils;
import org.chthonios.core.sdk.Attachments;
import jakarta.activation.DataHandler;
import org.apache.camel.Exchange;
import org.apache.camel.Processor;
import org.apache.camel.attachment.AttachmentMessage;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

import static org.chthonios.core.bus.Headers.*;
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
    Logger logger = LoggerFactory.getLogger(AttachmentsProcessor.class);

    Attachments attachments = new Attachments();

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
     * Processes an exchange by retrieving attachments from the distributed cache using the
     * attachment identifier header and adding them to the Camel {@link AttachmentMessage}.
     * Clears the cache entry after successful retrieval.
     *
     * @param exchange The Camel {@link Exchange} containing the attachment identifier header
     * @throws Exception If attachment retrieval or processing fails
     */
    public void process(Exchange exchange) throws Exception {
        String id = (String)exchange.getIn().getHeader(ATTACHMENTS_ID);
        if (StringUtils.isNotEmpty(id)){
            Map<String,byte[]> attachments = this.attachments.get(id).getBody();
            if (attachments != null && !attachments.isEmpty()) {
                AttachmentMessage attMsg = exchange.getIn(AttachmentMessage.class);
                for (Object key : attachments.keySet().toArray()){
                    attMsg.addAttachment((String)key,new DataHandler(new ByteArrayDataSource(attachments.get((String)key), MimeUtils.getMimeType((String)key))));
                }
                this.attachments.clear(id);
                logger.info("Attachments added for {} {} with {} {} at route {}",ATTACHMENTS_ID, id, CORRELATION_ID,exchange.getMessage().getHeader(CORRELATION_ID), exchange.getFromRouteId());
            } else {
                logger.info("No attachments found for {} {} with {} {} at route {}",ATTACHMENTS_ID, id, CORRELATION_ID,exchange.getMessage().getHeader(CORRELATION_ID), exchange.getFromRouteId());
            }
        }
    }
}
