ALTER TABLE offer ADD COLUMN discount_rate NUMERIC(5,2), ADD COLUMN discount_target VARCHAR(255);
ALTER TABLE invoice ADD COLUMN discount_rate NUMERIC(5,2), ADD COLUMN discount_target VARCHAR(255);
ALTER TABLE offer ADD CONSTRAINT offer_discount_valid CHECK (
    (discount_rate IS NULL AND discount_target IS NULL) OR
    (discount_rate IS NOT NULL AND discount_target IS NOT NULL AND discount_rate > 0 AND discount_rate <= 100 AND discount_target IN ('MATERIAL', 'ARBEITSZEIT')));
ALTER TABLE invoice ADD CONSTRAINT invoice_discount_valid CHECK (
    (discount_rate IS NULL AND discount_target IS NULL) OR
    (discount_rate IS NOT NULL AND discount_target IS NOT NULL AND discount_rate > 0 AND discount_rate <= 100 AND discount_target IN ('MATERIAL', 'ARBEITSZEIT')));
