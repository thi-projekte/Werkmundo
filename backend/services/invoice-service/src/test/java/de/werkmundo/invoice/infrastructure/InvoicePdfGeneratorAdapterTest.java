package de.werkmundo.invoice.infrastructure;

import de.werkmundo.invoice.document.infrastructure.PdfBoxDocumentPdfGenerator;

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
    void rendersCashDiscountConditionUsingSavedDateAndDiscountedTotal() throws Exception {
        AtomicReference<DocumentSnapshot> received = new AtomicReference<>();
        var adapter = new InvoicePdfGeneratorAdapter((type, snapshot) -> { received.set(snapshot); return PDF; });
        String draft = """
                {"createdAt":"2026-12-01T10:00:00","rechnungsnummer":"R-240","gesamtPreis":999,
                 "details":{"invoiceDate":"2026-12-28","serviceDate":"2026-12-20","name":"Testbetrieb"},
                 "discount":{"rate":10,"target":"MATERIAL"},"cashDiscount":{"rate":2,"days":7},
                 "kundendaten":{"vorname":"Test"},
                 "positions":[{"bezeichnung":"Material","menge":1,"einheit":"Stk.","einzelPreis":100,"positionsPreis":100,"type":"MATERIAL"},
                 {"bezeichnung":"Arbeit","menge":1,"einheit":"Std.","einzelPreis":50,"positionsPreis":50,"type":"ARBEITSZEIT"}]}
                """;
        adapter.generate(new ObjectMapper().readTree(draft));
        var snapshot = received.get();
        assertEquals(new BigDecimal("166.60"),snapshot.totalAmount());
        assertTrue(snapshot.cashDiscountCondition().contains("04.01.2027"));
        assertTrue(snapshot.cashDiscountCondition().contains("163,27"));
        byte[] rendered = new PdfBoxDocumentPdfGenerator().generate(DocumentType.INVOICE,snapshot);
        try (var pdf = org.apache.pdfbox.Loader.loadPDF(rendered)) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
            assertTrue(text.contains("7 Tage ab Rechnungsdatum"));
            assertTrue(text.contains("2% Skonto"));
            assertTrue(text.contains("166,60"));assertTrue(text.contains("163,27"));
        }
        for (String invalid : new String[]{draft.replace("\"days\":7","\"days\":1.5"),
                draft.replace("\"days\":7","\"days\":0"),draft.replace("\"days\":7","\"days\":2147483647")}) {
            assertThrows(BadRequestException.class, () -> adapter.generate(new ObjectMapper().readTree(invalid)));
        }
    }

    @Test
    void rendersDiscountAndRecalculatesTotalsForOfferAndInvoice() throws Exception {
        AtomicReference<DocumentSnapshot> received = new AtomicReference<>();
        var adapter = new InvoicePdfGeneratorAdapter((type, snapshot) -> { received.set(snapshot); return PDF; });
        adapter.generate(new ObjectMapper().readTree("""
                {"createdAt":"2026-12-13T10:00:00","rechnungsnummer":"R-241","gesamtPreis":999,
                 "discount":{"rate":12.5,"target":"MATERIAL"},"kundendaten":{"vorname":"Test"},
                 "positions":[{"bezeichnung":"Material","menge":2,"einheit":"Stk.","einzelPreis":12.50,"positionsPreis":25,"type":"MATERIAL"},
                 {"bezeichnung":"Arbeit","menge":1,"einheit":"Std.","einzelPreis":50,"positionsPreis":50,"type":"ARBEITSZEIT"}]}
                """));
        var snapshot = received.get();
        assertEquals(new BigDecimal("3.13"), snapshot.discountAmount());
        assertEquals(new BigDecimal("71.87"), snapshot.netAmount());
        assertEquals(new BigDecimal("85.53"), snapshot.totalAmount());
        for (var type : DocumentType.values()) {
            byte[] rendered = new PdfBoxDocumentPdfGenerator().generate(type, snapshot);
            try (var pdf = org.apache.pdfbox.Loader.loadPDF(rendered)) {
                String text = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
                assertTrue(text.contains("Rabatt 12.5% auf Material"));
                assertTrue(text.contains("3,13"));
                assertTrue(text.contains("85,53"));
            }

        }
    }

    @Test
    void keepsDiscountSummaryTogetherAfterManyLongPositions() throws Exception {
        var items = java.util.stream.IntStream.range(0, 40).mapToObj(i ->
                new DocumentSnapshot.LineItem("Position " + (i + 1) + " mit ausführlicher Beschreibung für die geplanten Montagearbeiten und das benötigte Material",
                        BigDecimal.ONE, "Stk.", new BigDecimal("10.00"), new BigDecimal("10.00"), "MATERIAL")).toList();
        var snapshot = new DocumentSnapshot(LocalDate.of(2026,12,13),"R-241",null,
                new DocumentSnapshot.Party("Testkunde","Testweg 1","test@example.com"), items,
                new BigDecimal("400"), java.util.List.of(new DocumentSnapshot.TaxLine("MwSt.",new BigDecimal("19"),new BigDecimal("76"))),
                new BigDecimal("476"),"EUR",null,null,
                new de.werkmundo.invoice.domain.Discount(new BigDecimal("10"),de.werkmundo.invoice.domain.InvoicePositionType.MATERIAL));
        for (var type : DocumentType.values()) {
            try (var pdf = org.apache.pdfbox.Loader.loadPDF(new PdfBoxDocumentPdfGenerator().generate(type,snapshot))) {
                assertTrue(pdf.getNumberOfPages() > 1);
                var stripper = new org.apache.pdfbox.text.PDFTextStripper();
                stripper.setStartPage(pdf.getNumberOfPages());
                String lastPage = stripper.getText(pdf);
                assertTrue(lastPage.contains("Rabatt 10% auf Material"));
                assertTrue(lastPage.contains("428,40"));
            }
        }
    }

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
            assertTrue(text.contains("PROJEKT / BETREFF"));
            assertTrue(text.contains("Badrenovierung"));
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
