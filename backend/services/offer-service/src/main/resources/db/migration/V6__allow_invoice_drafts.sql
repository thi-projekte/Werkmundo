ALTER TABLE invoice
    ALTER COLUMN rechnungsnummer DROP NOT NULL,
    ADD COLUMN sent_at TIMESTAMP;