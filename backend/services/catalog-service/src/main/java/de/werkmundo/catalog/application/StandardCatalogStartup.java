package de.werkmundo.catalog.application;

import de.werkmundo.catalog.domain.CatalogReader;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.nio.file.Path;
import java.util.Optional;

@ApplicationScoped
public class StandardCatalogStartup {
    private final ManageMaterialUseCase catalog;
    private final CatalogReader reader;
    private final Optional<String> csv;

    public StandardCatalogStartup(ManageMaterialUseCase catalog, CatalogReader reader,
                                  @ConfigProperty(name = "catalog.standard.csv") Optional<String> csv) {
        this.catalog = catalog;
        this.reader = reader;
        this.csv = csv;
    }

    void load(@Observes StartupEvent event) {
        if (csv.isPresent() && reader.status(CatalogReader.STANDARD_OWNER).articleCount() == 0) {
            catalog.importCsv(CatalogReader.STANDARD_OWNER, Path.of(csv.get()), "GROSS", null);
        }
    }
}
