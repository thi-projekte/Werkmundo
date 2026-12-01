ALTER TABLE material
    ADD COLUMN price_basis TEXT CHECK (price_basis IN ('NET', 'GROSS')),
    ADD COLUMN tax_rate NUMERIC CHECK (tax_rate BETWEEN 0 AND 100);
