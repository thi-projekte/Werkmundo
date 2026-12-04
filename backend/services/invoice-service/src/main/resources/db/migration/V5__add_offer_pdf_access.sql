CREATE TABLE offer_pdf_access (
    access_key UUID PRIMARY KEY,
    document_id TEXT NOT NULL REFERENCES documents(id) ON DELETE CASCADE
);