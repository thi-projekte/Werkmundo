ALTER TABLE invoice
    ADD COLUMN project_name VARCHAR(255);

UPDATE invoice i
SET project_name = (
    SELECT o.offer_title
    FROM offer o
    WHERE o.business_key = i.offer_business_key
)
WHERE EXISTS (
    SELECT 1
    FROM offer o
    WHERE o.business_key = i.offer_business_key
);
