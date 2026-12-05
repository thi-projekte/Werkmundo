package de.werkmundo.ai.infrastructure.auth;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.ext.Provider;

/** Merkt sich den eingehenden Authorization-Header in {@link IncomingAuthorization}. */
@Provider
public class IncomingAuthorizationFilter implements ContainerRequestFilter {

    private final IncomingAuthorization incoming;

    public IncomingAuthorizationFilter(IncomingAuthorization incoming) {
        this.incoming = incoming;
    }

    @Override
    public void filter(ContainerRequestContext request) {
        incoming.set(request.getHeaderString(HttpHeaders.AUTHORIZATION));
    }
}
