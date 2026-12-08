package de.werkmundo.offer.speechcapture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SpeechTranscriberTest {

    private SpeechTranscriber transcriber;
    private final byte[] audio = {1, 2, 3};

    @BeforeEach
    void setUp() {
        transcriber = new SpeechTranscriber();
        transcriber.providers = "deepgram,megallm";
        transcriber.deepgram = Mockito.mock(DeepgramClient.class);
        transcriber.megaLlm = Mockito.mock(MegaLlmTranscriptionClient.class);
        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(true);
        Mockito.when(transcriber.megaLlm.isConfigured()).thenReturn(true);
    }

    @Test
    void deepgramZuerst() throws Exception {
        Mockito.when(transcriber.deepgram.transcribe(audio, "audio/webm")).thenReturn("Zwei Eckventile");

        assertEquals("Zwei Eckventile", transcriber.transcribe(audio, "audio/webm"));
        Mockito.verify(transcriber.megaLlm, Mockito.never()).transcribe(Mockito.any(), Mockito.any());
    }

    @Test
    void deepgramFehler_dannMegaLlm() throws Exception {
        Mockito.when(transcriber.deepgram.transcribe(audio, "audio/webm"))
                .thenThrow(new DeepgramException("Deepgram returned HTTP status code 500"));
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm")).thenReturn("Zwei Eckventile");

        assertEquals("Zwei Eckventile", transcriber.transcribe(audio, "audio/webm"));
    }

    @Test
    void ohneDeepgramKey_direktMegaLlm() throws Exception {
        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(false);
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm")).thenReturn("Zwei Eckventile");

        assertEquals("Zwei Eckventile", transcriber.transcribe(audio, "audio/webm"));
        Mockito.verify(transcriber.deepgram, Mockito.never()).transcribe(Mockito.any(), Mockito.any());
    }

    @Test
    void letzterFehlerWirdWeitergegeben() throws Exception {
        Mockito.when(transcriber.deepgram.transcribe(audio, "audio/webm"))
                .thenThrow(new DeepgramException("Deepgram returned HTTP status code 500"));
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm"))
                .thenThrow(new TranscriptionException("MegaLLM HTTP 503"));

        TranscriptionException e = assertThrows(TranscriptionException.class,
                () -> transcriber.transcribe(audio, "audio/webm"));
        assertEquals("MegaLLM HTTP 503", e.getMessage());
    }

    @Test
    void leeresErgebnis_fragtNaechstenAnbieter() throws Exception {
        Mockito.when(transcriber.deepgram.transcribe(audio, "audio/webm")).thenReturn("");
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm")).thenReturn("Zwei Eckventile");

        assertEquals("Zwei Eckventile", transcriber.transcribe(audio, "audio/webm"));
    }

    @Test
    void ueberallLeerOderFehler_liefertLeer_stattFehler() throws Exception {
        Mockito.when(transcriber.deepgram.transcribe(audio, "audio/webm")).thenReturn("");
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm"))
                .thenThrow(new TranscriptionException("MegaLLM HTTP 503"));

        // Ein Anbieter hat "keine Sprache" gemeldet -> 422 "keine Sprache erkannt" statt 502.
        assertEquals("", transcriber.transcribe(audio, "audio/webm"));
    }

    @Test
    void reihenfolgeUndNichtKonfigurierteAnbieter() {
        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(false);
        transcriber.providers = " megallm , DEEPGRAM,megallm, unbekannt";
        assertEquals(List.of("megallm"), transcriber.configuredChain());

        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(true);
        transcriber.providers = "deepgram,megallm";
        assertEquals(List.of("deepgram", "megallm"), transcriber.configuredChain());
    }

    @Test
    void ohneAnbieter_klareFehlermeldung() {
        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(false);
        Mockito.when(transcriber.megaLlm.isConfigured()).thenReturn(false);

        TranscriptionException e = assertThrows(TranscriptionException.class,
                () -> transcriber.transcribe(audio, "audio/webm"));
        assertTrue(e.getMessage().contains("Kein Speech-to-Text-Anbieter"));
    }
}
