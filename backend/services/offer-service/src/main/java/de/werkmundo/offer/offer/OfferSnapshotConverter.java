package de.werkmundo.offer.offer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

/** Eigener JSON-Mapper: REST-Konfiguration darf gespeicherte Angebotsstände nicht verändern. */
@Converter
public class OfferSnapshotConverter implements AttributeConverter<OfferSnapshot, String> {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Override
    public String convertToDatabaseColumn(OfferSnapshot snapshot) {
        if (snapshot == null) return null;
        try {
            return MAPPER.writeValueAsString(snapshot);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Angebotsstand konnte nicht gespeichert werden", exception);
        }
    }

    @Override
    public OfferSnapshot convertToEntityAttribute(String value) {
        if (value == null) return null;
        try {
            return MAPPER.readValue(value, OfferSnapshot.class);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Gespeicherter Angebotsstand konnte nicht gelesen werden", exception);
        }
    }
}
