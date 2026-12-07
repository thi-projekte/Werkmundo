ALTER TABLE invoice
    ADD CONSTRAINT invoice_offer_unique UNIQUE (offer_business_key);
