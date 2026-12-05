package de.werkmundo.offer.offer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public class OfferAcceptanceRequest {
    @NotBlank(message = "Entscheidung darf nicht leer sein")
    public String entscheidung;

    @Size(max = 200, message = "Der Kommentar darf maximal 200 Zeichen lang sein")
    public String kommentar;
}