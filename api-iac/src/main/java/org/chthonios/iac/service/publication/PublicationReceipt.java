package org.chthonios.iac.service.publication;

/** Local queue acceptance or a committed protected intent. Neither confirms delivery. */
public record PublicationReceipt(String id, String correlationId) {}
