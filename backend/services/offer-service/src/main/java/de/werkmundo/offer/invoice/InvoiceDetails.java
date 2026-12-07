package de.werkmundo.offer.invoice;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** Editierbare Pflichtangaben für den bestehenden EUR-/19-%-Rechnungsfall. */
@Embeddable
public class InvoiceDetails {
    @Column(name = "invoice_date") public String invoiceDate;
    @Column(name = "service_date") public String serviceDate;
    @Column(name = "issuer_name") public String name;
    @Column(name = "issuer_street") public String street;
    @Column(name = "issuer_house_number") public String houseNumber;
    @Column(name = "issuer_zip_code") public String zipCode;
    @Column(name = "issuer_city") public String city;
    @Column(name = "issuer_email") public String email;
    @Column(name = "issuer_tax_number") public String taxNumber;
    @Column(name = "issuer_vat_id") public String vatId;
}
