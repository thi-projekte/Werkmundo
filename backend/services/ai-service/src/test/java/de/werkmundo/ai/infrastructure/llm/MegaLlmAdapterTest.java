package de.werkmundo.ai.infrastructure.llm;

import de.werkmundo.ai.application.LlmException;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Retry und Modell-Fallback des MegaLLM-Adapters (Backoff im Test auf 1 ms). */
class MegaLlmAdapterTest {

    private static Response ok(String content) {
        ChatResponse body = new ChatResponse(
                List.of(new ChatResponse.Choice(new ChatResponse.Message("assistant", content))), null);
        Response resp = Mockito.mock(Response.class);
        Mockito.when(resp.getStatus()).thenReturn(200);
        Mockito.when(resp.readEntity(ChatResponse.class)).thenReturn(body);
        return resp;
    }

    private static Response status(int code) {
        Response resp = Mockito.mock(Response.class);
        Mockito.when(resp.getStatus()).thenReturn(code);
        Mockito.when(resp.readEntity(String.class)).thenReturn("error " + code);
        return resp;
    }

    private static MegaLlmAdapter adapter(MegaLlmClient client, String model, String fallback) {
        return new MegaLlmAdapter(client, Optional.of("test-key"), model, Optional.ofNullable(fallback), 1);
    }

    @Test
    void ohneKey_nichtKonfiguriert() {
        MegaLlmAdapter a = new MegaLlmAdapter(Mockito.mock(MegaLlmClient.class), Optional.empty(),
                "m", Optional.empty(), 1);
        assertFalse(a.isConfigured());
        assertThrows(LlmException.class, () -> a.complete("sys", "user"));
    }

    @Test
    void primaerFehlschlag_nutztFallbackModell() {
        List<String> models = new ArrayList<>();
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenAnswer(inv -> {
            ChatRequest req = inv.getArgument(1);
            models.add(req.model());
            return "primaer".equals(req.model()) ? ok("") : ok("OK vom Fallback");
        });

        assertEquals("OK vom Fallback", adapter(client, "primaer", "fallback").complete("sys", "user"));
        assertEquals(List.of("primaer", "fallback"), models);
    }

    @Test
    void primaer503Exception_nutztFallback_nachRetries() {
        List<String> models = new ArrayList<>();
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenAnswer(inv -> {
            ChatRequest req = inv.getArgument(1);
            models.add(req.model());
            if ("primaer".equals(req.model())) {
                throw new WebApplicationException("Service Unavailable", 503);
            }
            return ok("OK vom Fallback");
        });

        assertEquals("OK vom Fallback", adapter(client, "primaer", "fallback").complete("sys", "user"));
        // Mit Fallback kein Retry auf dem Primaermodell, direkt 1x Fallback
        assertEquals(List.of("primaer", "fallback"), models);
        assertEquals("fallback", models.get(models.size() - 1));
    }

    @Test
    void transienter429_wirdWiederholt() {
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Response tooMany = status(429);
        Response okResp = ok("OK");
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class)))
                .thenReturn(tooMany, okResp);

        assertEquals("OK", adapter(client, "primaer", null).complete("sys", "user"));
        Mockito.verify(client, Mockito.times(2)).complete(Mockito.anyString(), Mockito.any(ChatRequest.class));
    }

    @Test
    void http400_keinRetry() {
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Response bad = status(400);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenReturn(bad);

        assertThrows(LlmException.class, () -> adapter(client, "primaer", null).complete("sys", "user"));
        Mockito.verify(client, Mockito.times(1)).complete(Mockito.anyString(), Mockito.any(ChatRequest.class));
    }

    @Test
    void fallbackGleichPrimaer_keinZweiterVersuch() {
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Response leer = ok("");
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenReturn(leer);

        assertThrows(LlmException.class, () -> adapter(client, "gleich", "gleich").complete("sys", "user"));
        Mockito.verify(client, Mockito.times(1)).complete(Mockito.anyString(), Mockito.any(ChatRequest.class));
    }

    @Test
    void mehrereFallbacks_werdenDerReiheNachProbiert() {
        List<String> models = new ArrayList<>();
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenAnswer(inv -> {
            ChatRequest req = inv.getArgument(1);
            models.add(req.model());
            return switch (req.model()) {
                case "gemini-a" -> status(503);
                case "gemini-b" -> status(400);
                default -> ok("OK von " + req.model());
            };
        });

        assertEquals("OK von claude", adapter(client, "gemini-a", " gemini-b, gemini-a ,,claude,gpt").complete("sys", "user"));
        assertEquals(List.of("gemini-a", "gemini-b", "claude"), models);
    }

    @Test
    void ausgefalleneModelle_kommenBeimNaechstenAufrufZuletzt() {
        List<String> models = new ArrayList<>();
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenAnswer(inv -> {
            ChatRequest req = inv.getArgument(1);
            models.add(req.model());
            return "gemini".equals(req.model()) ? status(503) : ok("OK");
        });
        MegaLlmAdapter a = adapter(client, "gemini", "claude");

        assertEquals("OK", a.complete("sys", "user"));
        assertEquals("OK", a.complete("sys", "user"));
        // Zweiter Aufruf faengt direkt beim funktionierenden Modell an.
        assertEquals(List.of("gemini", "claude", "claude"), models);
        assertEquals(List.of("claude", "gemini"), a.modelsInTryOrder());
    }

    @Test
    void http401_keinWeiteresModell() {
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Response unauthorized = status(401);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenReturn(unauthorized);

        assertThrows(LlmException.class, () -> adapter(client, "primaer", "fallback").complete("sys", "user"));
        Mockito.verify(client, Mockito.times(1)).complete(Mockito.anyString(), Mockito.any(ChatRequest.class));
    }

    @Test
    void haengendesPrimaermodell_fallbackLaeuftParallelUndGewinnt() {
        java.util.concurrent.CountDownLatch freigabe = new java.util.concurrent.CountDownLatch(1);
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenAnswer(inv -> {
            ChatRequest req = inv.getArgument(1);
            if ("primaer".equals(req.model())) {
                freigabe.await(5, java.util.concurrent.TimeUnit.SECONDS);   // haengt
                return ok("zu spaet");
            }
            return ok("OK vom Fallback");
        });
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newCachedThreadPool();
        try {
            MegaLlmAdapter a = new MegaLlmAdapter(client, Optional.of("k"), "primaer", Optional.of("fallback"), 1, pool, 100);
            long start = System.nanoTime();
            assertEquals("OK vom Fallback", a.complete("sys", "user"));
            org.junit.jupiter.api.Assertions.assertTrue((System.nanoTime() - start) / 1_000_000 < 3000);
            // Das haengende Modell kommt beim naechsten Aufruf zuletzt dran.
            assertEquals(List.of("fallback", "primaer"), a.modelsInTryOrder());
        } finally {
            freigabe.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void langsamesAberGueltigesPrimaermodell_gewinntWennFallbackScheitert() {
        MegaLlmClient client = Mockito.mock(MegaLlmClient.class);
        Mockito.when(client.complete(Mockito.anyString(), Mockito.any(ChatRequest.class))).thenAnswer(inv -> {
            ChatRequest req = inv.getArgument(1);
            if ("primaer".equals(req.model())) {
                Thread.sleep(400);
                return ok("OK vom Primaermodell");
            }
            return status(503);
        });
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newCachedThreadPool();
        try {
            MegaLlmAdapter a = new MegaLlmAdapter(client, Optional.of("k"), "primaer", Optional.of("fallback"), 1, pool, 100);
            assertEquals("OK vom Primaermodell", a.complete("sys", "user"));
        } finally {
            pool.shutdownNow();
        }
    }
}
