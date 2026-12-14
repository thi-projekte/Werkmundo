package de.werkmundo.offer.offer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateOfferTitleRequest(
        @NotNull
        @Size(max = 255)
        String title
) {
}
