package de.werkmundo.offer.speechcapture;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Waehlt den Speech-to-Text-Anbieter ({@code speech.provider}):
 * {@code megallm} (Standard, gleicher Key wie der ai-service) oder {@code deepgram}.
 */
@ApplicationScoped
public class SpeechTranscriber {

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
        return megaLlm.transcribe(audioData, contentType);
    }
}
