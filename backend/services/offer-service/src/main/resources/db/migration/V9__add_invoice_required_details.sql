ALTER TABLE invoice
    ADD COLUMN invoice_date VARCHAR(255),
    ADD COLUMN service_date VARCHAR(255),
    ADD COLUMN issuer_name VARCHAR(255),
    ADD COLUMN issuer_street VARCHAR(255),
    ADD COLUMN issuer_house_number VARCHAR(255),
    ADD COLUMN issuer_zip_code VARCHAR(255),
    ADD COLUMN issuer_city VARCHAR(255),
    ADD COLUMN issuer_email VARCHAR(255),
    ADD COLUMN issuer_tax_number VARCHAR(255),
    ADD COLUMN issuer_vat_id VARCHAR(255);
