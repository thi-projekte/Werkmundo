package de.werkmundo.contracts.processapi.common;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import org.jboss.logging.Logger;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Schreibt einen {@link ProcessApiException} als JSON-Fehler-Body:
 * {@code { "fehlercode": "...", "meldung": "...", "backend": "offer-service", "backendStatus": 409 }}.
 * Das BPMN-Skript liest bei 422 den {@code fehlercode} und wirft ihn als BPMN-Error.
 */
@Provider
public class ProcessApiExceptionMapper implements ExceptionMapper<ProcessApiException> {

    private static final Logger LOG = Logger.getLogger(ProcessApiExceptionMapper.class);

    @Override
    public Response toResponse(ProcessApiException exception) {
        LOG.warnf("process-api -> BPMN: HTTP %d %s: %s", exception.httpStatus(), exception.fehlercode(),
                exception.getMessage());
        Map<String, Object> fehler = new LinkedHashMap<>();
        fehler.put("fehlercode", exception.fehlercode());
        fehler.put("meldung", exception.getMessage());
        if (exception.backend() != null) {
            fehler.put("backend", exception.backend().serviceName());
        }
        if (exception.backendStatus() != null) {
            fehler.put("backendStatus", exception.backendStatus());
        }
        return Response.status(exception.httpStatus())
                .type(MediaType.APPLICATION_JSON)
                .entity(fehler)
                .build();
    }
}
