ALTER TABLE invoice ADD COLUMN cash_discount_rate NUMERIC(5,2), ADD COLUMN cash_discount_days INTEGER;
ALTER TABLE invoice ADD CONSTRAINT invoice_cash_discount_valid CHECK (
    (cash_discount_rate IS NULL AND cash_discount_days IS NULL) OR
    (cash_discount_rate IS NOT NULL AND cash_discount_days IS NOT NULL AND cash_discount_rate > 0 AND cash_discount_rate <= 100 AND cash_discount_days > 0));
