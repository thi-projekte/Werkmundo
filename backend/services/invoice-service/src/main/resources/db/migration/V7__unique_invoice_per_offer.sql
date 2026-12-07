ALTER TABLE invoices
    ADD CONSTRAINT invoices_owner_offer_unique UNIQUE (owner_id, offer_business_key);
