package de.werkmundo.ai.infrastructure.auth;

import jakarta.enterprise.context.RequestScoped;

/**
 * Authorization-Header des eingehenden Aufrufs (z. B. das Token des Handwerkers, das der
 * offer-service im Direktmodus mitschickt). Wird an den catalog-service weitergereicht, wenn
 * kein technisches Token aktiv ist - der catalog-service sucht dann im Katalog dieses Nutzers.
 */
@RequestScoped
public class IncomingAuthorization {

    private String header;

    public String header() {
        return header;
    }

    void set(String header) {
        this.header = header == null || header.isBlank() ? null : header;
    }
}
