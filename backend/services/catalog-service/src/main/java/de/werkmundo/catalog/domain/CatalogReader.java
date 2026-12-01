package de.werkmundo.catalog.domain;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CatalogReader {
    String STANDARD_OWNER = "!hager-standard";

    List<CatalogItem> search(String ownerId, String query, int limit);
    Optional<CatalogItem> find(String ownerId, UUID id);
    Status status(String ownerId);

    record Status(long articleCount, boolean standardCatalog) {}
}
