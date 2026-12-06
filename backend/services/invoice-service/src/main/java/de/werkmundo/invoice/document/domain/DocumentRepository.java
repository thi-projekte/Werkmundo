package de.werkmundo.invoice.document.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository {
    String save(Document document);

    String saveFinal(Document document);

    Optional<DocumentMetadata> findMetadataByIdAndOwner(String documentId, String ownerId);

    List<DocumentMetadata> findMetadataByOwner(String ownerId);

    Optional<DocumentMetadata> findLatestMetadataByReferenceAndOwner(
            DocumentType type, String referenceId, String ownerId);

    Optional<Document> findByIdAndOwner(String documentId, String ownerId);

    Optional<DocumentSendAttempt> findSendAttempt(String documentId, String attemptId);

    SendAttemptReservation reserveSendAttempt(
            String documentId, String ownerId, String attemptId, boolean explicitResend);

    DocumentSendAttempt completeSendAttempt(
            String documentId, String attemptId, boolean sent, String errorMessage);

    void grantOfferPdfAccess(String documentId, UUID accessKey);

    List<DocumentSendAttempt> findSendAttemptsByReferenceAndOwner(
            DocumentType type, String referenceId, String ownerId);
}
