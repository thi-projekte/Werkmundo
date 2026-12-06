package de.werkmundo.offer.speechcapture;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class DeepgramClientTest {

    private DeepgramClient deepgramClient;

    @BeforeEach
    public void setUp() {
        deepgramClient = new DeepgramClient();
        deepgramClient.objectMapper = new ObjectMapper();
    }

    @Test
    public void testParseTranscriptSuccess() throws Exception {
        String json = """
            {
              "results": {
                "channels": [
                  {
                    "alternatives": [
                      {
                        "transcript": "Hallo, das ist ein erfolgreicher Test"
                      }
                    ]
                  }
                ]
              }
            }
            """;

        String result = deepgramClient.parseTranscript(json);
        assertEquals("Hallo, das ist ein erfolgreicher Test", result);
    }

    @Test
    public void testParseTranscriptEmpty() throws Exception {
        String json = """
            {
              "results": {
                "channels": [
                  {
                    "alternatives": [
                      {
                        "transcript": "   "
                      }
                    ]
                  }
                ]
              }
            }
            """;

        String result = deepgramClient.parseTranscript(json);
        assertEquals("", result);
    }

    @Test
    public void testParseTranscriptMissingAlternatives() throws Exception {
        String json = """
            {
              "results": {
                "channels": [
                  {
                    "alternatives": []
                  }
                ]
              }
            }
            """;

        String result = deepgramClient.parseTranscript(json);
        assertEquals("", result);
    }

    @Test
    public void testParseTranscriptInvalidJson() {
        String invalidJson = "{ invalid json }";

        assertThrows(DeepgramException.class, () -> {
            deepgramClient.parseTranscript(invalidJson);
        });
    }

    @Test
    public void listenUrlUsesConfiguredModelAndGerman() {
        deepgramClient.model = "nova-3";
        deepgramClient.language = "de";
        String url = deepgramClient.listenUrl();
        assertTrue(url.startsWith("https://api.deepgram.com/v1/listen?"));
        assertTrue(url.contains("model=nova-3"));
        assertTrue(url.contains("language=de"));
        assertTrue(url.contains("smart_format=true"));
    }
}
