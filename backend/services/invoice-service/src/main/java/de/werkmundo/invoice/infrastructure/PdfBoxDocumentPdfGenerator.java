package de.werkmundo.invoice.infrastructure;

import de.werkmundo.invoice.document.application.port.DocumentPdfGenerator;
import de.werkmundo.invoice.document.domain.DocumentSnapshot;
import de.werkmundo.invoice.document.domain.DocumentSnapshot.LineItem;
import de.werkmundo.invoice.document.domain.DocumentSnapshot.Party;
import de.werkmundo.invoice.document.domain.DocumentSnapshot.TaxLine;
import de.werkmundo.invoice.document.domain.DocumentType;
import jakarta.enterprise.context.ApplicationScoped;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

@ApplicationScoped
public class PdfBoxDocumentPdfGenerator implements DocumentPdfGenerator {
    private static final DateTimeFormatter OFFER_DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final float OFFER_MARGIN = 48;
    private static final float OFFER_WIDTH = 499;
    private static final float OFFER_FOOTER_LIMIT = 120;
    private static final Color BRAND_PURPLE = new Color(41, 23, 65);
    private static final Color BRAND_GREEN = new Color(146, 210, 82);
    private static final Color LIGHT_PURPLE = new Color(247, 245, 250);
    private static final Color LIGHT_GREEN = new Color(243, 249, 236);
    private static final Color BORDER_COLOR = new Color(224, 221, 230);
    private static final Color BODY_COLOR = new Color(48, 45, 54);
    private static final Color MUTED_COLOR = new Color(105, 101, 111);
    private static final Color WARNING_COLOR = new Color(160, 45, 48);

    @Override
    public byte[] generate(DocumentType type, DocumentSnapshot snapshot) {
        return generateStyledDocument(type, snapshot);
    }

    private static byte[] generateStyledDocument(DocumentType type, DocumentSnapshot snapshot) {
        PDFont regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        PDFont bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                InputStream logoStream = PdfBoxDocumentPdfGenerator.class.getResourceAsStream("/werkmundo-logo.png")) {
            if (logoStream == null) {
                throw new IllegalStateException("Werkmundo logo resource is missing");
            }
            PDImageXObject logo =
                    PDImageXObject.createFromByteArray(document, logoStream.readAllBytes(), "werkmundo-logo");
            StyledPage page = new StyledPage(document, type, snapshot, logo, regular, bold, true);
            try {
                int itemIndex = 0;
                for (LineItem item : snapshot.items()) {
                    float rowHeight = page.itemHeight(item);
                    if (page.cursorY - rowHeight < OFFER_FOOTER_LIMIT + 20) {
                        page.drawFooter();
                        page.close();
                        page = new StyledPage(document, type, snapshot, logo, regular, bold, false);
                    }
                    page.drawItem(item, snapshot.taxLines(), itemIndex++);
                }

                if (page.cursorY - page.summaryHeight(snapshot) < OFFER_FOOTER_LIMIT + 20) {
                    page.drawFooter();
                    page.close();
                    page = new StyledPage(document, type, snapshot, logo, regular, bold, false);
                }
                page.drawSummary(snapshot);
                page.drawFooter();
            } finally {
                page.close();
            }
            document.save(output);
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Could not generate document PDF", exception);
        }
    }

    private static void drawText(
            PDPageContentStream content,
            String text,
            PDFont font,
            int size,
            Color color,
            float x,
            float y) throws IOException {
        content.beginText();
        content.setFont(font, size);
        content.setNonStrokingColor(color);
        content.newLineAtOffset(x, y);
        content.showText(text);
        content.endText();
    }

    private static void drawRightText(
            PDPageContentStream content,
            String text,
            PDFont font,
            int size,
            Color color,
            float right,
            float y) throws IOException {
        float width = font.getStringWidth(text) / 1000 * size;
        drawText(content, text, font, size, color, right - width, y);
    }

    private static void drawCenteredText(
            PDPageContentStream content,
            String text,
            PDFont font,
            int size,
            Color color,
            float left,
            float width,
            float y) throws IOException {
        float textWidth = font.getStringWidth(text) / 1000 * size;
        drawText(content, text, font, size, color, left + (width - textWidth) / 2, y);
    }

    private static List<String> wrapText(String text, PDFont font, int size, float width) throws IOException {
        List<String> lines = new ArrayList<>();
        String remaining = text == null ? "" : text.replaceAll("[\\r\\n\\t]+", " ").trim();
        while (!remaining.isEmpty()) {
            int end = remaining.length();
            while (end > 1 && font.getStringWidth(remaining.substring(0, end)) / 1000 * size > width) {
                int space = remaining.lastIndexOf(' ', end - 1);
                end = space > 0 ? space : end - 1;
            }
            lines.add(remaining.substring(0, end).trim());
            remaining = remaining.substring(end).trim();
        }
        return lines;
    }

    private static String offerMoney(BigDecimal value) {
        NumberFormat format = NumberFormat.getNumberInstance(Locale.GERMANY);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(value) + " €";
    }

    private static String quantityText(BigDecimal quantity, String unit) {
        String value = quantity.stripTrailingZeros().toPlainString();
        String normalizedUnit = unit == null ? "" : unit.strip();
        if (normalizedUnit.equalsIgnoreCase("Stück")
                || normalizedUnit.equalsIgnoreCase("Stk")
                || normalizedUnit.equalsIgnoreCase("Stk.")) {
            normalizedUnit = "Stk.";
        }
        return normalizedUnit.isEmpty() ? value : value + " " + normalizedUnit;
    }

    private static String itemTaxText(LineItem item, List<TaxLine> taxLines) {
        if (taxLines.isEmpty()) {
            return "—";
        }
        TaxLine tax = taxLines.get(0);
        if (tax.rate() == null) {
            return offerMoney(BigDecimal.ZERO);
        }
        BigDecimal amount = item.lineTotal()
                .multiply(tax.rate())
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return offerMoney(amount) + " (" + tax.rate().stripTrailingZeros().toPlainString() + "%)";
    }

    private static final class StyledPage implements AutoCloseable {
        private final float[] columnWidths;
        private static final float POSITION_NUMBER_WIDTH = 28;
        private static final float ROW_TEXT_SIZE = 9;
        private static final float ROW_LINE_HEIGHT = 12;

        private final PDPageContentStream content;
        private final PDFont regular;
        private final PDFont bold;
        private float cursorY;
        private boolean closed;

        StyledPage(
                PDDocument document,
                DocumentType type,
                DocumentSnapshot snapshot,
                PDImageXObject logo,
                PDFont regular,
                PDFont bold,
                boolean firstPage) throws IOException {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            content = new PDPageContentStream(document, page);
            this.regular = regular;
            this.bold = bold;
            columnWidths = type == DocumentType.OFFER
                    ? new float[]{270, 55, 75, 99}
                    : new float[]{220, 55, 75, 78, 71};

            float pageWidth = page.getMediaBox().getWidth();
            String documentName = type == DocumentType.OFFER ? "Angebot" : "Rechnung";
            String documentNumber = valueOrDash(
                    type == DocumentType.OFFER ? snapshot.referenceNumber() : snapshot.invoiceNumber());
            String documentHeading = documentName + " # " + documentNumber
                    + (type == DocumentType.INVOICE ? " (Platzhalter)" : "");
            String customerNumber = snapshot.customer().customerNumber();
            if (firstPage) {
                float logoWidth = 180;
                float logoHeight = logoWidth * logo.getHeight() / logo.getWidth();
                content.drawImage(logo, OFFER_MARGIN, 750, logoWidth, logoHeight);
                if (customerNumber != null && !customerNumber.isBlank()) {
                    String documentValue = documentNumber
                            + (type == DocumentType.INVOICE ? " (Platzhalter)" : "");
                    drawText(content, documentName + ":", bold, 9, BRAND_PURPLE, 320, 770);
                    drawText(content, "# " + documentValue, bold, 9, BRAND_PURPLE, 407, 770);
                    drawText(content, "Kundennummer:", bold, 9, BRAND_PURPLE, 320, 756);
                    drawText(content, customerNumber.replaceFirst("^KD-(\\d+)-(\\d+)$", "$1$2"),
                            bold, 9, BRAND_PURPLE, 407, 756);
                } else {
                    drawRightText(
                            content,
                            documentHeading,
                            bold,
                            9,
                            BRAND_PURPLE,
                            pageWidth - OFFER_MARGIN,
                            770);
                }
                float customerY = drawParagraph(
                        content, snapshot.customer().name(), bold, 10, BODY_COLOR,
                        OFFER_MARGIN, 718, 250, 13);
                customerY = drawParagraph(
                        content, snapshot.customer().address(), regular, 9, BODY_COLOR,
                        OFFER_MARGIN, customerY - 2, 250, 12);
                customerY = drawParagraph(
                        content, snapshot.customer().email(), regular, 9, MUTED_COLOR,
                        OFFER_MARGIN, customerY - 2, 250, 12);

                float issuerY = 726;
                if (snapshot.issuer() != null) {
                    Party issuer = snapshot.issuer();
                    drawText(content, "ABSENDER", bold, 9, BRAND_PURPLE, 320, issuerY);
                    issuerY = drawParagraph(content, issuer.name(), bold, 10,
                            BODY_COLOR, 320, issuerY - 16, 227, 13);
                    issuerY = drawParagraph(content, issuer.address(), regular, 9,
                            BODY_COLOR, 320, issuerY - 2, 227, 12);
                    issuerY = drawParagraph(content, issuer.email(), regular, 9,
                            MUTED_COLOR, 320, issuerY - 2, 227, 12);
                }

                float metadataY = Math.min(650, Math.min(customerY, issuerY) - 12);
                drawText(content, "DATUM", bold, 8, BRAND_GREEN, 320, metadataY);
                drawText(
                        content,
                        OFFER_DATE_FORMAT.format(snapshot.documentDate()),
                        regular,
                        10,
                        BODY_COLOR,
                        320,
                        metadataY - 15);
                cursorY = 623;
                if (snapshot.projectName() != null && !snapshot.projectName().isBlank()) {
                    drawText(content, "PROJEKT / BETREFF", bold, 8, BRAND_GREEN, OFFER_MARGIN, metadataY);
                    float projectEnd = drawParagraph(content, snapshot.projectName(), regular, 10,
                            BODY_COLOR, OFFER_MARGIN, metadataY - 15, 250, 12);
                    cursorY = Math.min(cursorY, projectEnd);
                }
            } else {
                float logoWidth = 145;
                float logoHeight = logoWidth * logo.getHeight() / logo.getWidth();
                content.drawImage(logo, OFFER_MARGIN, 755, logoWidth, logoHeight);
                drawRightText(
                        content,
                        documentHeading + " · Fortsetzung",
                        bold,
                        8,
                        BRAND_PURPLE,
                        pageWidth - OFFER_MARGIN,
                        770);
                cursorY = 716;
            }
            drawTableHeader();
        }

        private static String valueOrDash(String value) {
            return value == null || value.isBlank() ? "—" : value;
        }

        private static float drawParagraph(
                PDPageContentStream content,
                String text,
                PDFont font,
                int size,
                Color color,
                float x,
                float y,
                float width,
                float lineHeight) throws IOException {
            List<String> lines = wrapText(text, font, size, width);
            for (String line : lines) {
                drawText(content, line, font, size, color, x, y);
                y -= lineHeight;
            }
            return y;
        }

        private void drawTableHeader() throws IOException {
            float x = OFFER_MARGIN;
            float height = 28;
            float bottom = cursorY - height;
            content.setNonStrokingColor(BRAND_PURPLE);
            content.addRect(OFFER_MARGIN, bottom, OFFER_WIDTH, height);
            content.fill();

            String[] labels = {"BESCHREIBUNG", "MENGE", "PREIS", "GESAMT", "UST."};
            for (int i = 0; i < columnWidths.length; i++) {
                if (i == 0) {
                    drawCenteredText(content, "POS.", bold, 8, Color.WHITE, x, POSITION_NUMBER_WIDTH, bottom + 10);
                    drawText(content, labels[i], bold, 8, Color.WHITE, x + POSITION_NUMBER_WIDTH + 8, bottom + 10);
                } else {
                    drawCenteredText(content, labels[i], bold, 8, Color.WHITE, x, columnWidths[i], bottom + 10);
                }
                x += columnWidths[i];
            }
            content.setNonStrokingColor(BRAND_GREEN);
            content.addRect(OFFER_MARGIN, bottom - 2, OFFER_WIDTH, 2);
            content.fill();
            cursorY = bottom - 5;
        }

        private float itemHeight(LineItem item) throws IOException {
            float descriptionWidth = columnWidths[0] - POSITION_NUMBER_WIDTH - 16;
            int lineCount = Math.max(1,
                    wrapText(item.description(), regular, (int) ROW_TEXT_SIZE, descriptionWidth).size());
            int discountLines = item.discountRate() == null ? 0 : 1;
            return Math.max(discountLines == 0 ? 30 : 42,
                    (lineCount + discountLines) * ROW_LINE_HEIGHT + 12);
        }

        private void drawItem(LineItem item, List<TaxLine> taxLines, int index) throws IOException {
            List<String> description = wrapText(
                    item.description(), regular, (int) ROW_TEXT_SIZE, columnWidths[0] - POSITION_NUMBER_WIDTH - 16);
            float height = itemHeight(item);
            float bottom = cursorY - height + 5;
            content.setNonStrokingColor(index % 2 == 0 ? Color.WHITE : LIGHT_PURPLE);
            content.addRect(OFFER_MARGIN, bottom, OFFER_WIDTH, height);
            content.fill();

            float rowY = cursorY - 8;
            float textY = rowY;
            drawCenteredText(
                    content, Integer.toString(index + 1), regular, (int) ROW_TEXT_SIZE,
                    BODY_COLOR, OFFER_MARGIN, POSITION_NUMBER_WIDTH, textY);
            for (String line : description) {
                drawText(content, line, regular, (int) ROW_TEXT_SIZE, BODY_COLOR,
                        OFFER_MARGIN + POSITION_NUMBER_WIDTH + 8, textY);
                textY -= ROW_LINE_HEIGHT;
            }

            float x = OFFER_MARGIN + columnWidths[0];
            drawCenteredText(
                    content,
                    quantityText(item.quantity(), item.unit()),
                    regular,
                    8,
                    BODY_COLOR,
                    x,
                    columnWidths[1],
                    rowY);
                    x += columnWidths[1];
                    drawCenteredText(content, offerMoney(item.unitPrice()), regular, 8, BODY_COLOR,
                            x, columnWidths[2], rowY);
                    x += columnWidths[2];
                    drawCenteredText(content, offerMoney(item.lineTotal()), regular, 8, BODY_COLOR,
                            x, columnWidths[3], rowY);
         if (columnWidths.length == 5) {
             x += columnWidths[3];
             drawCenteredText(content, itemTaxText(item, taxLines), regular, 7, BODY_COLOR,
                     x, columnWidths[4], rowY);
         }

         if (item.discountRate() != null) {
             float discountY = textY;
             drawText(content, "Rabatt (" + item.discountRate().stripTrailingZeros().toPlainString() + " %)",
                     regular, 8, BODY_COLOR, OFFER_MARGIN + POSITION_NUMBER_WIDTH + 8, discountY);
             drawCenteredText(content, "-" + offerMoney(item.positionDiscountAmount()), regular, 8,
                     BODY_COLOR, OFFER_MARGIN + columnWidths[0] + columnWidths[1] + columnWidths[2],
                     columnWidths[3], discountY);
         }

            content.setStrokingColor(BORDER_COLOR);
            content.setLineWidth(0.5f);
            content.moveTo(OFFER_MARGIN, bottom);
            content.lineTo(OFFER_MARGIN + OFFER_WIDTH, bottom);
            content.stroke();
            cursorY -= height;
        }

        private float summaryHeight(DocumentSnapshot snapshot) throws IOException {
            float height = (snapshot.taxLines().size() + 2) * 20 + 42;
            if (snapshot.discount() != null) height += 40;
            if (snapshot.cashDiscount() != null) height += wrapText(snapshot.cashDiscountCondition(), regular, 9, OFFER_WIDTH).size() * 14 + 12;
            if (snapshot.notes() != null && !snapshot.notes().isBlank()) {
                height += Math.max(1, wrapText(snapshot.notes(), regular, 8, OFFER_WIDTH).size()) * 12 + 8;
            }
            return height;
        }

        private void drawSummary(DocumentSnapshot snapshot) throws IOException {
            float x = OFFER_MARGIN + 250;
            float width = OFFER_WIDTH - 250;
            float y = cursorY - 24;

            if (snapshot.discount() != null) {
                drawRightText(content, "Zwischensumme", regular, 9, BODY_COLOR, x + 135, y);
                drawRightText(content, offerMoney(snapshot.netAmount().add(snapshot.discountAmount())), regular, 9,
                        BODY_COLOR, OFFER_MARGIN + OFFER_WIDTH, y);
                y -= 20;
                drawRightText(content, snapshot.discountLabel(), regular, 8, BODY_COLOR, x + 135, y);
                drawRightText(content, "-" + offerMoney(snapshot.discountAmount()), regular, 9,
                        BODY_COLOR, OFFER_MARGIN + OFFER_WIDTH, y);
                y -= 20;
            }
            drawRightText(content, "Zwischensumme netto", regular, 9, BODY_COLOR, x + 135, y);
            drawRightText(content, offerMoney(snapshot.netAmount()), regular, 9, BODY_COLOR, OFFER_MARGIN + OFFER_WIDTH, y);
            y -= 20;
            for (TaxLine tax : snapshot.taxLines()) {
                String label = tax.rate() == null ? tax.label() : tax.label() + " (" + tax.rate().stripTrailingZeros().toPlainString() + "%)";
                drawRightText(content, label, regular, 9, BODY_COLOR, x + 135, y);
                drawRightText(content, offerMoney(tax.amount()), regular, 9, BODY_COLOR, OFFER_MARGIN + OFFER_WIDTH, y);
                y -= 20;
            }
            y -= 8;

            content.setNonStrokingColor(LIGHT_GREEN);

            content.setNonStrokingColor(LIGHT_GREEN);
            content.addRect(x, y - 6, width, 23);
            content.fill();
            content.setStrokingColor(BRAND_GREEN);
            content.setLineWidth(0.8f);
            content.moveTo(x, y + 17);
            content.lineTo(x + width, y + 17);
            content.stroke();
            drawRightText(content, "Gesamtpreis", bold, 10, BRAND_PURPLE, x + 135, y + 2);
            drawRightText(content, offerMoney(snapshot.totalAmount()), bold, 10, BRAND_PURPLE, OFFER_MARGIN + OFFER_WIDTH, y + 2);
            cursorY = y - 20;

            if (snapshot.cashDiscount() != null) {
                cursorY = drawParagraph(content, snapshot.cashDiscountCondition(), regular, 9, BODY_COLOR,
                        OFFER_MARGIN, cursorY, OFFER_WIDTH, 14) - 12;
            }
            if (snapshot.notes() != null && !snapshot.notes().isBlank()) {
                drawParagraph(
                        content,
                        "Hinweis: " + snapshot.notes(),
                        regular,
                        8,
                        snapshot.items().isEmpty() ? WARNING_COLOR : MUTED_COLOR,
                        OFFER_MARGIN,
                        cursorY,
                        OFFER_WIDTH,
                        12);
            }
        }

        private void drawFooter() throws IOException {
            content.setStrokingColor(BORDER_COLOR);
            content.setLineWidth(0.6f);
            content.moveTo(OFFER_MARGIN, 99);
            content.lineTo(OFFER_MARGIN + OFFER_WIDTH, 99);
            content.stroke();
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                content.close();
                closed = true;
            }
        }
    }

}