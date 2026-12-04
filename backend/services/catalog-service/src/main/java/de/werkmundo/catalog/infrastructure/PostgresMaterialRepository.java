package de.werkmundo.catalog.infrastructure;

import de.werkmundo.catalog.domain.CatalogItem;
import de.werkmundo.catalog.domain.CatalogReader;
import de.werkmundo.catalog.domain.Material;
import de.werkmundo.catalog.domain.MaterialRepository;
import io.agroal.api.AgroalDataSource;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@ApplicationScoped
public class PostgresMaterialRepository implements MaterialRepository, CatalogReader {
    private static final String ACTIVE_OWNER = """
            COALESCE((SELECT owner_id FROM material WHERE owner_id = ? LIMIT 1), '%s')
            """.formatted(STANDARD_OWNER);

    private final AgroalDataSource dataSource;

    public PostgresMaterialRepository(AgroalDataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    @Transactional
    public void replace(String ownerId, List<Material> materials, String priceBasis, BigDecimal taxRate) {
        String sql = """
                INSERT INTO material (owner_id, article_number, name, manufacturer, description,
                                      category, unit, price, currency, price_basis, tax_rate)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (owner_id, article_number) DO UPDATE SET
                    name = EXCLUDED.name, manufacturer = EXCLUDED.manufacturer,
                    description = EXCLUDED.description, category = EXCLUDED.category,
                    unit = EXCLUDED.unit, price = EXCLUDED.price, currency = EXCLUDED.currency,
                    price_basis = EXCLUDED.price_basis, tax_rate = EXCLUDED.tax_rate
                """;
        try (var connection = dataSource.getConnection(); var statement = connection.prepareStatement(sql)) {
            // Serialize imports per owner, including the first import; readers retain the committed catalog.
            try (var lock = connection.prepareStatement("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))")) {
                lock.setString(1, ownerId);
                lock.execute();
            }
            for (Material material : materials) {
                statement.setString(1, ownerId);
                statement.setString(2, material.articleNumber());
                statement.setString(3, material.name());
                statement.setString(4, material.manufacturer());
                statement.setString(5, material.description());
                statement.setString(6, material.category());
                statement.setString(7, material.unit());
                statement.setBigDecimal(8, material.price());
                statement.setString(9, material.currency());
                statement.setString(10, priceBasis);
                statement.setBigDecimal(11, taxRate);
                statement.addBatch();
            }
            statement.executeBatch();
            try (var delete = connection.prepareStatement(
                    "DELETE FROM material WHERE owner_id = ? AND NOT (article_number = ANY (?))")) {
                delete.setString(1, ownerId);
                var articles = connection.createArrayOf("text", materials.stream().map(Material::articleNumber).toArray(String[]::new));
                try {
                    delete.setArray(2, articles);
                    delete.executeUpdate();
                } finally {
                    articles.free();
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Katalog konnte nicht gespeichert werden", e);
        }
    }

    /** Hoechstens so viele Suchwoerter werden ausgewertet. */
    static final int MAX_SEARCH_WORDS = 8;

    /**
     * Suche im aktiven Katalog. Jedes Wort der Suche muss (als Teilstring, ohne Gross/Klein) in
     * Artikelnummer, Name, Hersteller, Beschreibung oder Kategorie vorkommen - die Reihenfolge der
     * Woerter ist egal ("Steckdose alu" findet "Steckdose 1-fach SCHUKO ... aluminium").
     * Sortierung nach Relevanz: exakte Artikelnummer, ganzer Begriff im Namen, Anzahl der Woerter
     * im Namen, Name beginnt mit einem der Woerter, kuerzerer Name, Artikelnummer.
     * Ein einzelnes Wort verhaelt sich wie bisher (Teilstringsuche).
     */
    @Override
    public List<CatalogItem> search(String ownerId, String query, int limit) {
        List<String> words = searchWords(query);
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        StringBuilder sql = new StringBuilder("SELECT * FROM material WHERE owner_id = ").append(ACTIVE_OWNER);
        List<Object> params = new ArrayList<>();
        params.add(ownerId);
        String text = "lower(concat_ws(' ', article_number, name, manufacturer, description, category))";
        for (String word : words) {
            sql.append(" AND strpos(").append(text).append(", ?) > 0");
            params.add(word);
        }
        if (words.isEmpty()) {
            sql.append(" ORDER BY article_number");
        } else {
            sql.append(" ORDER BY (lower(article_number) = ?) DESC, (strpos(lower(name), ?) > 0) DESC, (");
            params.add(needle);
            params.add(needle);
            for (int i = 0; i < words.size(); i++) {
                sql.append(i == 0 ? "" : " + ").append("(strpos(lower(name), ?) > 0)::int");
                params.add(words.get(i));
            }
            sql.append(") DESC, (");
            for (int i = 0; i < words.size(); i++) {
                sql.append(i == 0 ? "" : " OR ").append("strpos(lower(name), ?) = 1");
                params.add(words.get(i));
            }
            sql.append(") DESC, length(name), article_number");
        }
        sql.append(" LIMIT ?");
        params.add(limit);

        try (var connection = dataSource.getConnection(); var statement = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                statement.setObject(i + 1, params.get(i));
            }
            try (var rows = statement.executeQuery()) {
                List<CatalogItem> result = new ArrayList<>();
                while (rows.next()) result.add(item(rows));
                return result;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Katalog konnte nicht durchsucht werden", e);
        }
    }

    static List<String> searchWords(String query) {
        if (query == null || query.isBlank()) return List.of();
        return java.util.Arrays.stream(query.trim().toLowerCase(Locale.ROOT).split("\s+"))
                .filter(word -> !word.isEmpty())
                .distinct()
                .limit(MAX_SEARCH_WORDS)
                .toList();
    }

    @Override
    public Optional<CatalogItem> find(String ownerId, UUID id) {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("SELECT * FROM material WHERE owner_id = " + ACTIVE_OWNER + " AND id = ?")) {
            statement.setString(1, ownerId);
            statement.setObject(2, id);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? Optional.of(item(rows)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Artikel konnte nicht geladen werden", e);
        }
    }

    @Override
    public Status status(String ownerId) {
        try (var connection = dataSource.getConnection();
             var statement = connection.prepareStatement("SELECT count(*), coalesce(bool_or(owner_id = '" + STANDARD_OWNER
                     + "'), false) FROM material WHERE owner_id = " + ACTIVE_OWNER)) {
            statement.setString(1, ownerId);
            try (var rows = statement.executeQuery()) {
                rows.next();
                return new Status(rows.getLong(1), rows.getBoolean(2));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Katalogstatus konnte nicht geladen werden", e);
        }
    }

    private CatalogItem item(ResultSet row) throws SQLException {
        return new CatalogItem(row.getObject("id", UUID.class), row.getString("article_number"),
                row.getString("name"), row.getString("manufacturer"), row.getString("description"),
                row.getString("category"), row.getString("unit"), row.getBigDecimal("price"), row.getString("currency"),
                row.getString("price_basis"), row.getBigDecimal("tax_rate"));
    }
}
