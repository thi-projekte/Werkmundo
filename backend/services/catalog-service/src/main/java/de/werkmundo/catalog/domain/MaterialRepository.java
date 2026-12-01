package de.werkmundo.catalog.domain;

import java.math.BigDecimal;
import java.util.List;

public interface MaterialRepository {
    void replace(String ownerId, List<Material> materials, String priceBasis, BigDecimal taxRate);
}
