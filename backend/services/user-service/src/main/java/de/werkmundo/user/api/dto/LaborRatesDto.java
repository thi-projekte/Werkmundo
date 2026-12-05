package de.werkmundo.user.api.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Verrechnungssaetze je Mitarbeitergruppe (Profil → Mitarbeiter), z. B. Meister 115 €/h.
 * Der offer-service bepreist damit die von der KI erkannten Arbeitszeiten ("7 Meisterstunden").
 *
 * <pre>{ "verrechnungssaetze": [ { "gruppe": "Meister", "stundensatz": 115.00 } ] }</pre>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class LaborRatesDto {

    public static final int MAX_EINTRAEGE = 20;
    private static final ObjectMapper JSON = new ObjectMapper();

    public List<Satz> verrechnungssaetze = new ArrayList<>();

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Satz(String gruppe, BigDecimal stundensatz) {}

    /** Ungueltige Eintraege (leere Gruppe, negativer oder fehlender Satz) als Fehlermeldung, sonst null. */
    public String validate() {
        if (verrechnungssaetze == null) {
            return "verrechnungssaetze fehlt";
        }
        if (verrechnungssaetze.size() > MAX_EINTRAEGE) {
            return "Hoechstens " + MAX_EINTRAEGE + " Mitarbeitergruppen";
        }
        for (Satz s : verrechnungssaetze) {
            if (s == null || s.gruppe() == null || s.gruppe().isBlank() || s.gruppe().length() > 50) {
                return "Jede Mitarbeitergruppe braucht einen Namen (max. 50 Zeichen)";
            }
            if (s.stundensatz() == null || s.stundensatz().signum() < 0
                    || s.stundensatz().compareTo(BigDecimal.valueOf(100000)) >= 0) {
                return "Ungueltiger Verrechnungssatz fuer " + s.gruppe();
            }
        }
        return null;
    }

    public String toJson() {
        try {
            return JSON.writeValueAsString(verrechnungssaetze.stream()
                    .map(s -> new Satz(s.gruppe().strip(), s.stundensatz()))
                    .toList());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Verrechnungssaetze nicht serialisierbar", e);
        }
    }

    public static LaborRatesDto fromJson(String json) {
        LaborRatesDto dto = new LaborRatesDto();
        if (json == null || json.isBlank()) {
            return dto;
        }
        try {
            dto.verrechnungssaetze = new ArrayList<>(JSON.readValue(json, new TypeReference<List<Satz>>() {}));
        } catch (JsonProcessingException e) {
            // Defekte Altdaten nicht nach aussen geben, sondern wie "nichts hinterlegt" behandeln.
            dto.verrechnungssaetze = new ArrayList<>();
        }
        return dto;
    }
}
