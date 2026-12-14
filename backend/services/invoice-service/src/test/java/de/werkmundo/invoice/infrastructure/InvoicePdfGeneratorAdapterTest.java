package de.werkmundo.invoice.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.werkmundo.invoice.document.domain.DocumentSnapshot;
import de.werkmundo.invoice.document.domain.DocumentType;
import jakarta.ws.rs.BadRequestException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InvoicePdfGeneratorAdapterTest {
    private static final byte[] PDF = {1, 2, 3};

    @Test
    void mapsInvoiceDraftAndDelegatesPdfGeneration() throws Exception {
        AtomicReference<DocumentSnapshot> receivedSnapshot = new AtomicReference<>();
        var adapter = new InvoicePdfGeneratorAdapter((type, snapshot) -> {
            assertEquals(DocumentType.INVOICE, type);
            receivedSnapshot.set(snapshot);
            return PDF;
        });

        byte[] result = adapter.generate(new ObjectMapper().readTree("""
                {
                  "createdAt": "2026-11-23T12:30:00",
                  "rechnungsnummer": "R-123",
                  "projectName": "Badrenovierung",
                  "gesamtPreis": 30.00,
                  "kundendaten": {
                    "vorname": "Ada",
                    "nachname": "Lovelace",
                    "kundennummer": "KD-202612-0001",
                    "strasse": "Hauptstrasse",
                    "hausnummer": "1",
                    "plz": "12345",
                    "ort": "Berlin",
                    "email": "ada@example.com"
                  },
                  "positions": [{
                    "bezeichnung": "Material",
                    "menge": 2,
                    "einheit": "Stk.",
                    "einzelPreis": 15.00,
                    "positionsPreis": 30.00
                  }]
                }
                """));

        assertSame(PDF, result);
        DocumentSnapshot snapshot = receivedSnapshot.get();
        assertEquals(LocalDate.of(2026, 11, 23), snapshot.documentDate());
        assertEquals("R-123", snapshot.invoiceNumber());
        assertEquals("Badrenovierung", snapshot.projectName());
        assertEquals("Ada Lovelace", snapshot.customer().name());
        assertEquals("Hauptstrasse 1 12345 Berlin", snapshot.customer().address());
        assertEquals("ada@example.com", snapshot.customer().email());
        assertEquals("KD-202612-0001", snapshot.customer().customerNumber());
        assertEquals(new BigDecimal("2"), snapshot.items().get(0).quantity());
        assertEquals(0, new BigDecimal("35.70").compareTo(snapshot.totalAmount()));
        assertEquals("EUR", snapshot.currency());
    }

    @Test
    void usesSavedInvoiceDetailsAndCalculatesStandardTax() throws Exception {
        AtomicReference<DocumentSnapshot> received = new AtomicReference<>();
        var adapter = new InvoicePdfGeneratorAdapter((type, snapshot) -> { received.set(snapshot); return PDF; });
        adapter.generate(new ObjectMapper().readTree("""
                {"createdAt":"2026-01-01T10:00:00", "rechnungsnummer":"RE-123", "projectName":"Badrenovierung",
                 "gesamtPreis":30.00,
                 "issuer":{"name":"Aktuelles Profil"},
                 "details":{"invoiceDate":"2026-12-06", "serviceDate":"2026-12-01",
                    "name":"Gespeicherter Betrieb", "street":"Testweg", "houseNumber":"1",
                    "zipCode":"12345", "city":"Berlin", "email":"betrieb@example.com", "taxNumber":"123/456/78901"},
                 "kundendaten":{"vorname":"Max", "nachname":"Kunde"},
                 "positions":[{"bezeichnung":"Material", "menge":2, "einheit":"Stück", "einzelPreis":15, "positionsPreis":30}]}
                """));
        var snapshot = received.get();
        assertEquals(LocalDate.of(2026, 12, 6), snapshot.documentDate());
        assertEquals("Badrenovierung", snapshot.projectName());
        assertEquals("Gespeicherter Betrieb", snapshot.issuer().name());
        assertEquals("Testweg 1 12345 Berlin", snapshot.issuer().address());
        assertEquals("Leistungsdatum: 2026-12-01 · Steuernummer: 123/456/78901", snapshot.notes());
        assertEquals(0, new BigDecimal("5.70").compareTo(snapshot.taxLines().getFirst().amount()));
        assertEquals(0, new BigDecimal("35.70").compareTo(snapshot.totalAmount()));
        byte[] rendered = new PdfBoxDocumentPdfGenerator().generate(DocumentType.INVOICE, snapshot);
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(rendered)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertTrue(text.contains("Gespeicherter Betrieb"));
            assertTrue(text.contains("Projekt/Betreff: Badrenovierung"));
            assertTrue(text.contains("Leistungsdatum: 2026-12-01"));
            assertTrue(text.contains("Steuernummer: 123/456/78901"));
            assertTrue(text.contains("06.12.2026"));
        }
    }

    @Test
    void rejectsInvoiceDraftWithoutInvoiceNumber() throws Exception {
        var adapter = new InvoicePdfGeneratorAdapter((type, snapshot) -> PDF);

        assertThrows(BadRequestException.class,
                () -> adapter.generate(new ObjectMapper().readTree("""
                        {
                          "createdAt": "2026-11-23T12:30:00",
                          "gesamtPreis": 0,
                          "kundendaten": {},
                          "positions": [{
                            "bezeichnung": "Material",
                            "menge": 1,
                            "einzelPreis": 0,
                            "positionsPreis": 0
                          }]
                        }
                        """)));
    }
}
