ALTER TABLE invoices ADD COLUMN discount_rate NUMERIC(5,2), ADD COLUMN discount_target VARCHAR(255);
ALTER TABLE invoices ADD CONSTRAINT invoices_discount_valid CHECK (
    (discount_rate IS NULL AND discount_target IS NULL) OR
    (discount_rate IS NOT NULL AND discount_target IS NOT NULL AND discount_rate > 0 AND discount_rate <= 100 AND discount_target IN ('MATERIAL', 'ARBEITSZEIT')));
