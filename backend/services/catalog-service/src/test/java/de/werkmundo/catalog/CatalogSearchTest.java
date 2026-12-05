package de.werkmundo.catalog;

import de.werkmundo.catalog.domain.CatalogItem;
import de.werkmundo.catalog.domain.CatalogReader;
import de.werkmundo.catalog.domain.Material;
import de.werkmundo.catalog.domain.MaterialRepository;
import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Mehrwort-Suche: alle Woerter muessen vorkommen, Reihenfolge egal, Treffer nach Relevanz. */
@QuarkusTest
@EnabledIfEnvironmentVariable(named = "CATALOG_TEST_DATABASE", matches = "true")
class CatalogSearchTest {
    private static final String OWNER = "search";

    @Inject MaterialRepository repository;
    @Inject CatalogReader reader;
    @Inject AgroalDataSource dataSource;

    @BeforeEach
    void setUp() throws SQLException {
        try (var connection = dataSource.getConnection(); var statement = connection.createStatement()) {
            statement.executeUpdate("DELETE FROM material WHERE owner_id = '" + OWNER + "'");
        }
        repository.replace(OWNER, List.of(
                material("BRA1201", "Blende CEE-Steckdose aus Aluminium zu Brüstungskanal"),
                material("GS1022LAN", "Steckdose 1-fach SCHUKO Direkt Klipping 45x45 33° aluminium"),
                material("GS1022WHI", "Steckdose 1-fach SCHUKO Direkt Klipping 45x45 33° weiß"),
                material("NRS0003", "Anschlussblock 3 Steckdosen Klemmtechnik Aluminium eloxiert"),
                material("FZ413XE", "Dünnblechschraube M6x13 Torx T30 (50 Stück)")), "NET", null);
    }

    @Test
    void alleWoerterMuessenVorkommenReihenfolgeEgal() {
        assertEquals(List.of("GS1022LAN", "BRA1201", "NRS0003"), articles(reader.search(OWNER, "alu steckdos", 15)));
    }

    @Test
    void nameBeginntMitDemErstenWortKommtZuerst() {
        assertEquals("GS1022LAN", articles(reader.search(OWNER, "steckdos alu", 15)).getFirst());
    }

    @Test
    void einzelnesWortBleibtTeilstringsuche() {
        assertEquals(List.of("FZ413XE"), articles(reader.search(OWNER, "schraube", 15)));
        assertEquals(4, reader.search(OWNER, "Steckdose", 15).size());
    }

    @Test
    void exakteArtikelnummerZuerst() {
        assertEquals("GS1022WHI", articles(reader.search(OWNER, "gs1022whi", 15)).getFirst());
    }

    @Test
    void fehlendesWortGibtKeinenTreffer() {
        assertEquals(List.of(), reader.search(OWNER, "Steckdose Edelstahl", 15));
    }

    private static List<String> articles(List<CatalogItem> items) {
        return items.stream().map(CatalogItem::articleNumber).toList();
    }

    private static Material material(String article, String name) {
        return new Material(article, name, "Hager", "Art.-Nr. " + article + " - " + name, "", "Stk",
                new BigDecimal("10"), "EUR");
    }
}
