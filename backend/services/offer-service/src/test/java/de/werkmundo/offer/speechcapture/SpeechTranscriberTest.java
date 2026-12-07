package de.werkmundo.offer.speechcapture;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.*;

class SpeechTranscriberTest {

    private SpeechTranscriber transcriber;
    private final byte[] audio = {1, 2, 3};

    @BeforeEach
    void setUp() {
        transcriber = new SpeechTranscriber();
        transcriber.provider = "megallm";
        transcriber.megaLlm = Mockito.mock(MegaLlmTranscriptionClient.class);
        transcriber.deepgram = Mockito.mock(DeepgramClient.class);
    }

    @Test
    void fallsBackToDeepgramWhenAllMegaLlmModelsFail() throws Exception {
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm"))
                .thenThrow(new TranscriptionException("MegaLLM HTTP 503"));
        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(true);
        Mockito.when(transcriber.deepgram.transcribe(audio, "audio/webm")).thenReturn("Zwei Eckventile");

        assertEquals("Zwei Eckventile", transcriber.transcribe(audio, "audio/webm"));
    }

    @Test
    void rethrowsMegaLlmErrorWithoutDeepgramKey() throws Exception {
        Mockito.when(transcriber.megaLlm.transcribe(audio, "audio/webm"))
                .thenThrow(new TranscriptionException("MegaLLM HTTP 503"));
        Mockito.when(transcriber.deepgram.isConfigured()).thenReturn(false);

        TranscriptionException e = assertThrows(TranscriptionException.class,
                () -> transcriber.transcribe(audio, "audio/webm"));
        assertEquals("MegaLLM HTTP 503", e.getMessage());
        Mockito.verify(transcriber.deepgram, Mockito.never()).transcribe(Mockito.any(), Mockito.any());
    }
}
