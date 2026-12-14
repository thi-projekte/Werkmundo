package de.werkmundo.offer.processengine;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import org.eclipse.microprofile.rest.client.inject.RegisterRestClient;

import java.util.List;
import java.util.Map;

/**
 * Fragt die Process Engine, ob eine Ausführung auf eine Nachricht wartet
 * ({@code GET /engine-rest/execution?businessKey=…&messageEventSubscriptionName=…}).
 */
@Path("/execution")
@RegisterRestClient
public interface ProcessEngineExecutionRestClient {

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    List<Map<String, Object>> wartendeAusfuehrungen(@QueryParam("businessKey") String businessKey,
                                                    @QueryParam("messageEventSubscriptionName") String messageName);
}
