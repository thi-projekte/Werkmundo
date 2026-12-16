ALTER TABLE offer_position
    ADD COLUMN discount_rate NUMERIC(5, 2),
    ADD CONSTRAINT offer_position_discount_rate_valid
        CHECK (discount_rate > 0 AND discount_rate <= 100);