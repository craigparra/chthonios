package org.chthonios.iac.service.publication;

/** Acceptance by the local producer queue. */
public record PublicationReceipt(String id, String correlationId) {}
