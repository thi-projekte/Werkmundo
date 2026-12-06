package de.werkmundo.ai.domain;

/**
 * Vom Handwerker ausgesprochene Arbeitszeit, z. B. "7 Meisterstunden" → {@code ("Meister", 7)}.
 * Der offer-service bepreist sie mit dem Verrechnungssatz dieser Mitarbeitergruppe aus dem Profil.
 *
 * @param gruppe  Mitarbeitergruppe (Meister, Geselle, Helfer, Auszubildende) oder {@code null},
 *                wenn keine genannt wurde ("3 Stunden")
 * @param stunden Stunden (Aufwand, kein Preis)
 */
public record Arbeitszeit(String gruppe, Double stunden) {
}
