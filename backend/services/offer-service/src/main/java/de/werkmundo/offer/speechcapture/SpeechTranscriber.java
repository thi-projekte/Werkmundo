package de.werkmundo.offer.speechcapture;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.List;

/**
 * Speech-to-Text mit mehreren Anbietern in fester Reihenfolge ({@code speech.providers},
 * kommagetrennt, Standard {@code deepgram,megallm}): erst Deepgram, dann MegaLLM (Gemini-Hauptmodell,
 * danach die Fallback-Modelle aus {@code speech.megallm.model-fallback}).
 *
 * <p>Nicht konfigurierte Anbieter werden uebersprungen. Scheitert einer mit Fehler, kommt der
 * naechste dran; ebenso bei leerem Ergebnis (keine Sprache erkannt). Nach
 * {@link #NEXT_PROVIDER_BUDGET_MS} startet kein weiterer Anbieter, sonst liefe eine stille Aufnahme
 * durch alle Anbieter in das 60-s-Proxy-Timeout.
 */
@ApplicationScoped
public class SpeechTranscriber {

    private static final Logger LOG = Logger.getLogger(SpeechTranscriber.class);

    /**
     * Danach wird kein weiterer Anbieter mehr gestartet. MegaLLM darf bis zu 50 s brauchen, darum nur,
     * wenn Deepgram schnell gescheitert ist (nicht konfiguriert, Fehler) - sonst Proxy-Timeout 60 s.
     * Ein langsamer Deepgram-Lauf (lange Aufnahme, bis 40 s) bekommt dafuer die ganze Zeit.
     */
    static final long NEXT_PROVIDER_BUDGET_MS = 10_000;

    @ConfigProperty(name = "speech.providers", defaultValue = "deepgram,megallm")
    String providers;

    @Inject
    DeepgramClient deepgram;

    @Inject
    MegaLlmTranscriptionClient megaLlm;

    public String transcribe(byte[] audioData, String contentType) throws TranscriptionException {
        List<String> chain = configuredChain();
        if (chain.isEmpty()) {
            throw new TranscriptionException("Kein Speech-to-Text-Anbieter konfiguriert "
                    + "(DEEPGRAM_API_KEY oder MEGALLM_API_KEY setzen).");
        }
        long chainStart = System.currentTimeMillis();
        TranscriptionException last = null;
        boolean noSpeechReported = false;
        for (int i = 0; i < chain.size(); i++) {
            String provider = chain.get(i);
            if (i > 0 && System.currentTimeMillis() - chainStart > NEXT_PROVIDER_BUDGET_MS) {
                LOG.warnf("Kein weiterer Speech-to-Text-Anbieter, bereits %d ms vergangen.",
                        System.currentTimeMillis() - chainStart);
                break;
            }
            long start = System.currentTimeMillis();
            try {
                String transcript = transcribeWith(provider, audioData, contentType);
                LOG.infof("Transkription mit %s nach %d ms (%d Zeichen).",
                        provider, System.currentTimeMillis() - start, transcript.length());
                if (!transcript.isBlank()) {
                    return transcript;
                }
                // Leer = keine Sprache erkannt -> naechsten Anbieter fragen, solange Zeit bleibt.
                noSpeechReported = true;
            } catch (TranscriptionException e) {
                LOG.warnf("Transkription mit %s fehlgeschlagen nach %d ms: %s",
                        provider, System.currentTimeMillis() - start, e.getMessage());
                last = e;
            }
        }
        if (last != null && !noSpeechReported) {
            throw last;
        }
        return "";
    }

    /** Anbieter aus {@code speech.providers}, die konfiguriert sind, ohne Duplikate. */
    List<String> configuredChain() {
        List<String> chain = new ArrayList<>();
        for (String p : providers.split(",")) {
            String id = p.trim().toLowerCase();
            if (!chain.contains(id) && isConfigured(id)) {
                chain.add(id);
            }
        }
        return chain;
    }

    private boolean isConfigured(String provider) {
        return switch (provider) {
            case "deepgram" -> deepgram.isConfigured();
            case "megallm" -> megaLlm.isConfigured();
            default -> {
                LOG.warnf("Unbekannter Speech-to-Text-Anbieter '%s' in SPEECH_PROVIDERS wird ignoriert.", provider);
                yield false;
            }
        };
    }

    private String transcribeWith(String provider, byte[] audioData, String contentType)
            throws TranscriptionException {
        return switch (provider) {
            case "deepgram" -> deepgram.transcribe(audioData, contentType);
            default -> megaLlm.transcribe(audioData, contentType);
        };
    }
}
