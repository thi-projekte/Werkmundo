package de.werkmundo.offer.speechcapture;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Waehlt den Speech-to-Text-Anbieter ({@code speech.provider}):
 * {@code megallm} (Standard, gleicher Key wie der ai-service) oder {@code deepgram}.
 */
@ApplicationScoped
public class SpeechTranscriber {

    private static final Logger LOG = Logger.getLogger(SpeechTranscriber.class);

    @ConfigProperty(name = "speech.provider", defaultValue = "megallm")
    String provider;

    @Inject
    MegaLlmTranscriptionClient megaLlm;

    @Inject
    DeepgramClient deepgram;

    public String transcribe(byte[] audioData, String contentType) throws TranscriptionException {
        if ("deepgram".equalsIgnoreCase(provider.trim())) {
            return deepgram.transcribe(audioData, contentType);
        }
        try {
            return megaLlm.transcribe(audioData, contentType);
        } catch (TranscriptionException e) {
            // Letzter Ausweg, wenn bei MegaLLM alle Modelle ausfallen: Deepgram, sofern ein Key gesetzt ist.
            if (!deepgram.isConfigured()) {
                throw e;
            }
            LOG.warnf("MegaLLM-Transkription fehlgeschlagen (%s), versuche Deepgram.", e.getMessage());
            return deepgram.transcribe(audioData, contentType);
        }
    }
}
