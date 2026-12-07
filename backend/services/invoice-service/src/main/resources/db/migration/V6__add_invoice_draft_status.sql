ALTER TABLE invoices ADD COLUMN status varchar(32);

-- Eine bereits vergebene Nummer belegt allein keinen abgeschlossenen Status.
-- Solche Bestandsdaten werden deshalb nicht automatisch als Entwurf eingeordnet.
UPDATE invoices SET status = 'ENTWURF' WHERE rechnungsnummer IS NULL;

ALTER TABLE invoices ALTER COLUMN status SET DEFAULT 'ENTWURF';
