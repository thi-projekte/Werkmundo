package de.werkmundo.ai.infrastructure.auth;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.test.junit.QuarkusTest;

import jakarta.inject.Inject;

import org.eclipse.microprofile.context.ManagedExecutor;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Der Authorization-Header muss im Hintergrund-Thread auch dann noch da sein, wenn der Request
 * (wie im Process-Engine-Pfad nach der 202-Antwort) schon beendet ist.
 */
@QuarkusTest
class AuthorizationContextProviderTest {

    @Inject
    ManagedExecutor executor;

    @Inject
    IncomingAuthorization incoming;

    @Test
    void headerUeberlebtDasEndeDesRequests() throws Exception {
        ManagedContext request = Arc.container().requestContext();
        CountDownLatch requestBeendet = new CountDownLatch(1);
        CompletableFuture<String> imHintergrund;

        request.activate();
        try {
            incoming.set("Bearer test-token");
            imHintergrund = executor.supplyAsync(() -> {
                try {
                    requestBeendet.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return IncomingAuthorization.aktuellerHeader();
            });
        } finally {
            request.terminate();
        }
        requestBeendet.countDown();

        assertEquals("Bearer test-token", imHintergrund.get(5, TimeUnit.SECONDS));
    }

    @Test
    void ohneRequestKeinHeader() throws Exception {
        assertNull(executor.supplyAsync(IncomingAuthorization::aktuellerHeader).get(5, TimeUnit.SECONDS));
    }
}
