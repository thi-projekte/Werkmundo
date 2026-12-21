package de.werkmundo.invoice.document.infrastructure;

import de.werkmundo.invoice.document.domain.Document;
import de.werkmundo.invoice.document.domain.DocumentMetadata;
import de.werkmundo.invoice.document.domain.DocumentRepository;
import de.werkmundo.invoice.document.domain.DocumentSendAttempt;
import de.werkmundo.invoice.document.domain.DocumentType;
import de.werkmundo.invoice.document.domain.SendAttemptReservation;
import io.agroal.api.AgroalDataSource;
import io.quarkus.arc.lookup.LookupIfProperty;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
@LookupIfProperty(name = "document.storage.postgres.enabled", stringValue = "true")
public class PostgresDocumentRepository implements DocumentRepository {
    private static final String METADATA_COLUMNS = "id, reference_id, document_type, file_name";
    private static final String SELECT_METADATA = "SELECT " + METADATA_COLUMNS + " FROM documents";
    private static final String ORDER_NEWEST = " ORDER BY created_at DESC, id DESC";

    private final Instance<AgroalDataSource> dataSource;

    @Inject
    public PostgresDocumentRepository(Instance<AgroalDataSource> dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public String save(Document document) {
        String id = UUID.randomUUID().toString();
        String sql = """
                INSERT INTO documents
                    (id, owner_id, document_type, reference_id, customer_id, recipient_email, file_name, pdf_content)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (var connection = dataSource.get().getConnection(); var statement = connection.prepareStatement(sql)) {
            statement.setString(1, id);
            statement.setString(2, document.ownerId());
            statement.setString(3, document.type().name());
            statement.setString(4, document.referenceId());
            statement.setString(5, document.customerId());
            statement.setString(6, document.recipientEmail());
            statement.setString(7, document.fileName());
            statement.setBytes(8, document.pdfContent());
            statement.executeUpdate();
            return id;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not store document", exception);
        }
    }

    @Override
    public String saveFinal(Document document) {
        String sql = """
                INSERT INTO documents
                    (id, owner_id, document_type, reference_id, customer_id, recipient_email, file_name, pdf_content)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        String ownerId = document.ownerId();
        String type = document.type().name();
        String referenceId = document.referenceId();
        String lockKey = ownerId.length() + ":" + ownerId
                + type.length() + ":" + type + referenceId.length() + ":" + referenceId;
        try (var connection = dataSource.get().getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement(
                    "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
                lock.setString(1, lockKey);
                lock.executeQuery().close();
            }

            String existingId = null;
            try (var statement = connection.prepareStatement("""
                    SELECT id FROM documents
                    WHERE owner_id = ? AND document_type = ? AND reference_id = ?
                    ORDER BY created_at DESC, id DESC
                    LIMIT 1
                    FOR UPDATE
                    """)) {
                statement.setString(1, document.ownerId());
                statement.setString(2, document.type().name());
                statement.setString(3, document.referenceId());
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        existingId = result.getString("id");
                    }
                }
            }

            if (existingId != null) {
                boolean hasSendAttempts;
                try (var statement = connection.prepareStatement(
                        "SELECT EXISTS (SELECT 1 FROM document_send_attempts WHERE document_id = ?)")) {
                    statement.setString(1, existingId);
                    try (ResultSet result = statement.executeQuery()) {
                        result.next();
                        hasSendAttempts = result.getBoolean(1);
                    }
                }
                if (!hasSendAttempts) {
                    try (var statement = connection.prepareStatement("""
                            UPDATE documents
                            SET customer_id = ?, recipient_email = ?, file_name = ?, pdf_content = ?
                            WHERE id = ?
                            """)) {
                        statement.setString(1, document.customerId());
                        statement.setString(2, document.recipientEmail());
                        statement.setString(3, document.fileName());
                        statement.setBytes(4, document.pdfContent());
                        statement.setString(5, existingId);
                        statement.executeUpdate();
                    }
                }
                connection.commit();
                return existingId;
            }

            String id = UUID.randomUUID().toString();
            try (var statement = connection.prepareStatement(sql)) {
                statement.setString(1, id);
                statement.setString(2, document.ownerId());
                statement.setString(3, document.type().name());
                statement.setString(4, document.referenceId());
                statement.setString(5, document.customerId());
                statement.setString(6, document.recipientEmail());
                statement.setString(7, document.fileName());
                statement.setBytes(8, document.pdfContent());
                statement.executeUpdate();
            }
            connection.commit();
            return id;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not store final document", exception);
        }
    }

    @Override
    public Optional<DocumentMetadata> findMetadataByIdAndOwner(String documentId, String ownerId) {
        return query(SELECT_METADATA + " WHERE id = ? AND owner_id = ?",
                PostgresDocumentRepository::readMetadata, documentId, ownerId).stream().findFirst();
    }

    @Override
    public List<DocumentMetadata> findMetadataByOwner(String ownerId) {
        return query(SELECT_METADATA + " WHERE owner_id = ?" + ORDER_NEWEST,
                PostgresDocumentRepository::readMetadata, ownerId);
    }

    @Override
    public Optional<DocumentMetadata> findLatestMetadataByReferenceAndOwner(
            DocumentType type, String referenceId, String ownerId) {
        String sql = SELECT_METADATA + " WHERE owner_id = ? AND document_type = ? AND reference_id = ?"
                + ORDER_NEWEST + " LIMIT 1";
        return query(sql, PostgresDocumentRepository::readMetadata, ownerId, type.name(), referenceId)
                .stream().findFirst();
    }

    @Override
    public Optional<Document> findByIdAndOwner(String documentId, String ownerId) {
        String sql = """
                SELECT document_type, reference_id, owner_id, customer_id, recipient_email, file_name, pdf_content
                FROM documents WHERE id = ? AND owner_id = ?
                """;
        return query(sql, row -> new Document(
                DocumentType.valueOf(row.getString("document_type")), row.getString("reference_id"),
                row.getString("owner_id"), row.getString("customer_id"), row.getString("recipient_email"),
                row.getString("file_name"), row.getBytes("pdf_content")), documentId, ownerId).stream().findFirst();
    }

    @Override
    public Optional<DocumentSendAttempt> findSendAttempt(String documentId, String attemptId) {
        return query("""
                SELECT attempt_id, document_id, document_type, reference_id, recipient_email,
                       attempted_at, completed_at, result, error_message
                FROM document_send_attempts WHERE document_id = ? AND attempt_id = CAST(? AS UUID)
                """, PostgresDocumentRepository::readSendAttempt, documentId, attemptId).stream().findFirst();
    }

    @Override
    public SendAttemptReservation reserveSendAttempt(
            String documentId, String ownerId, String attemptId, boolean explicitResend) {
        UUID parsedAttemptId = UUID.fromString(attemptId);
        try (var connection = dataSource.get().getConnection()) {
            connection.setAutoCommit(false);
            try {
                try (var statement = connection.prepareStatement(
                        "SELECT id FROM documents WHERE id = ? AND owner_id = ? FOR UPDATE")) {
                    statement.setString(1, documentId);
                    statement.setString(2, ownerId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new IllegalArgumentException("Document was not found");
                        }
                    }
                }

                DocumentSendAttempt existingAttempt = findSendAttempt(connection, documentId, attemptId);
                if (existingAttempt != null) {
                    connection.commit();
                    return new SendAttemptReservation(existingAttempt, false);
                }

                DocumentSendAttempt latestAttempt = findLatestSendAttempt(connection, documentId);
                if (latestAttempt != null
                        && ("IN_PROGRESS".equals(latestAttempt.result()) || !explicitResend)) {
                    connection.commit();
                    return new SendAttemptReservation(latestAttempt, false);
                }

                String documentType;
                String referenceId;
                String recipientEmail;
                try (var statement = connection.prepareStatement(
                        "SELECT document_type, reference_id, recipient_email FROM documents WHERE id = ?")) {
                    statement.setString(1, documentId);
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next()) {
                            throw new IllegalArgumentException("Document was not found");
                        }
                        documentType = result.getString("document_type");
                        referenceId = result.getString("reference_id");
                        recipientEmail = result.getString("recipient_email");
                    }
                }

                try (var statement = connection.prepareStatement("""
                        INSERT INTO document_send_attempts
                            (attempt_id, document_id, document_type, reference_id, recipient_email, result)
                        VALUES (?, ?, ?, ?, ?, 'IN_PROGRESS')
                        """)) {
                    statement.setObject(1, parsedAttemptId);
                    statement.setString(2, documentId);
                    statement.setString(3, documentType);
                    statement.setString(4, referenceId);
                    statement.setString(5, recipientEmail);
                    statement.executeUpdate();
                }

                DocumentSendAttempt attempt = findSendAttempt(connection, documentId, attemptId);
                connection.commit();
                return new SendAttemptReservation(attempt, true);
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not reserve document send attempt", exception);
        }
    }

    @Override
    public DocumentSendAttempt completeSendAttempt(
            String documentId, String attemptId, boolean sent, String errorMessage) {
        String result = sent ? "SENT" : "FAILED";
        String sql = """
                UPDATE document_send_attempts
                SET result = ?, error_message = ?, completed_at = clock_timestamp()
                WHERE document_id = ? AND attempt_id = ? AND result IN ('IN_PROGRESS', 'UNKNOWN')
                """;
        try (var connection = dataSource.get().getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, result);
            statement.setString(2, errorMessage);
            statement.setString(3, documentId);
            statement.setObject(4, UUID.fromString(attemptId));
            if (statement.executeUpdate() != 1) {
                return findSendAttempt(documentId, attemptId)
                        .orElseThrow(() -> new IllegalStateException("Send attempt was not found"));
            }
            return findSendAttempt(documentId, attemptId)
                    .orElseThrow(() -> new IllegalStateException("Completed send attempt was not found"));
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not complete document send attempt", exception);
        }
    }

    @Override
    public List<DocumentSendAttempt> findSendAttemptsByReferenceAndOwner(
            DocumentType type, String referenceId, String ownerId) {
        markOverdueSendAttemptsUnknown(type, referenceId, ownerId);
        String sql = """
                SELECT a.attempt_id, a.document_id, a.document_type, a.reference_id,
                       a.recipient_email, a.attempted_at,
                       a.completed_at, a.result, a.error_message
                FROM document_send_attempts a
                JOIN documents d ON d.id = a.document_id
                WHERE d.owner_id = ? AND d.document_type = ? AND d.reference_id = ?
                ORDER BY a.attempted_at DESC, a.attempt_id DESC
                """;
        return query(sql, PostgresDocumentRepository::readSendAttempt, ownerId, type.name(), referenceId);
    }

    private void markOverdueSendAttemptsUnknown(
            DocumentType type, String referenceId, String ownerId) {
        String sql = """
                UPDATE document_send_attempts a
                SET result = 'UNKNOWN'
                FROM documents d
                WHERE d.id = a.document_id
                  AND d.owner_id = ?
                  AND d.document_type = ?
                  AND d.reference_id = ?
                  AND a.result = 'IN_PROGRESS'
                  AND a.attempted_at <= clock_timestamp() - INTERVAL '15 minutes'
                """;
        try (var connection = dataSource.get().getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setString(1, ownerId);
            statement.setString(2, type.name());
            statement.setString(3, referenceId);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not update overdue document send attempts", exception);
        }
    }

    @Override
    public void grantOfferPdfAccess(String documentId, UUID accessKey) {
        String sql = "INSERT INTO offer_pdf_access (access_key, document_id) VALUES (?, ?)";
        try (var connection = dataSource.get().getConnection();
             var statement = connection.prepareStatement(sql)) {
            statement.setObject(1, accessKey);
            statement.setString(2, documentId);
            statement.executeUpdate();
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not grant offer PDF access", exception);
        }
    }

    public Optional<UUID> findOfferPdfAccessKey(String documentId) {
        return query("SELECT access_key FROM offer_pdf_access WHERE document_id = ? LIMIT 1",
                row -> row.getObject("access_key", UUID.class), documentId).stream().findFirst();
    }

    public Optional<Document> findSharedOfferPdf(UUID accessKey) {
        String sql = """
                SELECT d.document_type, d.reference_id, d.owner_id, d.customer_id,
                       d.recipient_email, d.file_name, d.pdf_content
                FROM offer_pdf_access a
                JOIN documents d ON d.id = a.document_id
                WHERE a.access_key = CAST(? AS uuid) AND d.document_type = 'OFFER'
                """;

        return query(sql, row -> new Document(
                DocumentType.valueOf(row.getString("document_type")),
                row.getString("reference_id"),
                row.getString("owner_id"),
                row.getString("customer_id"),
                row.getString("recipient_email"),
                row.getString("file_name"),
                row.getBytes("pdf_content")), accessKey.toString()).stream().findFirst();
    }

    private <T> List<T> query(String sql, RowMapper<T> mapper, String... parameters) {
        try (var connection = dataSource.get().getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int index = 0; index < parameters.length; index++) {
                statement.setString(index + 1, parameters[index]);
            }
            try (ResultSet result = statement.executeQuery()) {
                List<T> rows = new ArrayList<>();
                while (result.next()) {
                    rows.add(mapper.read(result));
                }
                return rows;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not read documents", exception);
        }
    }

    private static DocumentSendAttempt findSendAttempt(
            java.sql.Connection connection, String documentId, String attemptId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT attempt_id, document_id, document_type, reference_id, recipient_email,
                       attempted_at, completed_at, result, error_message
                FROM document_send_attempts WHERE document_id = ? AND attempt_id = ?
                """)) {
            statement.setString(1, documentId);
            statement.setObject(2, UUID.fromString(attemptId));
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? readSendAttempt(result) : null;
            }
        }
    }

    private static DocumentSendAttempt findLatestSendAttempt(
            java.sql.Connection connection, String documentId) throws SQLException {
        try (var statement = connection.prepareStatement("""
                SELECT attempt_id, document_id, document_type, reference_id, recipient_email,
                       attempted_at, completed_at, result, error_message
                FROM document_send_attempts WHERE document_id = ?
                ORDER BY attempted_at DESC, attempt_id DESC LIMIT 1
                """)) {
            statement.setString(1, documentId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? readSendAttempt(result) : null;
            }
        }
    }

    private static DocumentSendAttempt readSendAttempt(ResultSet row) throws SQLException {
        Timestamp attemptedAt = row.getTimestamp("attempted_at");
        Timestamp completedAt = row.getTimestamp("completed_at");
        return new DocumentSendAttempt(
                row.getString("attempt_id"),
                row.getString("document_id"),
                DocumentType.valueOf(row.getString("document_type")),
                row.getString("reference_id"),
                row.getString("recipient_email"),
                attemptedAt == null ? null : attemptedAt.toInstant(),
                completedAt == null ? null : completedAt.toInstant(),
                row.getString("result"),
                row.getString("error_message"));
    }

    private static DocumentMetadata readMetadata(ResultSet row) throws SQLException {
        return new DocumentMetadata(row.getString("id"), row.getString("reference_id"),
                DocumentType.valueOf(row.getString("document_type")), row.getString("file_name"));
    }

    @FunctionalInterface
    private interface RowMapper<T> {
        T read(ResultSet row) throws SQLException;
    }
}
