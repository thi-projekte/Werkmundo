package de.werkmundo.offer.user;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Antwort von {@code GET /api/users/profile/labor-rates}: Verrechnungssaetze je
 * Mitarbeitergruppe (Meister, Geselle, ...) aus dem Profil des Handwerkers.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class LaborRatesResponse {

    public List<Satz> verrechnungssaetze = new ArrayList<>();

    @JsonIgnoreProperties(ignoreUnknown = true)
    public static class Satz {
        public String gruppe;
        public BigDecimal stundensatz;

        public Satz() {
        }

        public Satz(String gruppe, BigDecimal stundensatz) {
            this.gruppe = gruppe;
            this.stundensatz = stundensatz;
        }
    }
}
