package de.werkmundo.ai.infrastructure.processengine;

import com.fasterxml.jackson.databind.ObjectMapper;

import de.werkmundo.ai.application.StubResultGenerator;
import de.werkmundo.ai.domain.Angebotspositionen;
import de.werkmundo.ai.domain.ErgebnisKi;
import de.werkmundo.ai.domain.ProcessType;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CamundaWorkflowNotifierTest {

    private final ErgebnisKi ergebnis = new StubResultGenerator().generate(ProcessType.ERSTANGEBOT);

    private static Response status(int code) {
        return Response.status(code).build();
    }

    @Test
    void erfolg_beimErstenVersuch() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenReturn(status(204));

        new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeErgebnis("BK-1", ergebnis);

        verify(client, times(1)).correlate(any());
    }

    @Test
    void http400_wirdWiederholt_bisSubscriptionDaIst() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenReturn(status(400), status(400), status(204));

        new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeErgebnis("BK-1", ergebnis);

        verify(client, times(3)).correlate(any());
    }

    @Test
    void http400_nachAllenVersuchen_wirft() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenAnswer(inv -> status(400));

        assertThrows(IllegalStateException.class,
                () -> new CamundaWorkflowNotifier(client, new ObjectMapper(), 3, 1).sendeErgebnis("BK-1", ergebnis));
        verify(client, times(3)).correlate(any());
    }

    @Test
    void http500_wirftSofort() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenReturn(status(500));

        assertThrows(IllegalStateException.class,
                () -> new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeErgebnis("BK-1", ergebnis));
        verify(client, times(1)).correlate(any());
    }

    @Test
    void engineNichtErreichbar_wirftVerstaendlicheMeldung() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenThrow(new ProcessingException("Connection refused"));

        assertThrows(IllegalStateException.class,
                () -> new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeErgebnis("BK-1", ergebnis));
    }

    @Test
    void ergebnis_mitPositionen_meldetErfolg() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenReturn(status(204));

        new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeErgebnis("BK-1", ergebnis);

        ArgumentCaptor<CamundaCorrelationRequest> captor = ArgumentCaptor.forClass(CamundaCorrelationRequest.class);
        verify(client).correlate(captor.capture());
        CamundaCorrelationRequest gesendet = captor.getValue();
        assertEquals("angebotspositionenEingegangen", gesendet.messageName());
        assertEquals(Boolean.TRUE, gesendet.processVariables().get("positionsermittlungErfolgreich").value());
        assertTrue(gesendet.processVariables().containsKey("angebotspositionen"));
    }

    @Test
    void ergebnis_ohnePositionen_meldetKeinenErfolg() {
        ErgebnisKi leer = new ErgebnisKi(new Angebotspositionen(List.of(), List.of(), List.of()), List.of(), null);
        assertFalse(CamundaWorkflowNotifier.hatPositionen(leer));
    }

    @Test
    void fehlschlag_meldetFalse_ohneErgebnis() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenReturn(status(204));

        new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeFehlschlag("BK-9", "LLM down");

        ArgumentCaptor<CamundaCorrelationRequest> captor = ArgumentCaptor.forClass(CamundaCorrelationRequest.class);
        verify(client).correlate(captor.capture());
        assertEquals(Boolean.FALSE, captor.getValue().processVariables().get("positionsermittlungErfolgreich").value());
        assertFalse(captor.getValue().processVariables().containsKey("angebotspositionen"));
    }

    @Test
    void eigenerMessageName_ausKonfiguration() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any())).thenReturn(status(204));

        new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1, "ergebnisKI").sendeErgebnis("BK-1", ergebnis);

        ArgumentCaptor<CamundaCorrelationRequest> captor = ArgumentCaptor.forClass(CamundaCorrelationRequest.class);
        verify(client).correlate(captor.capture());
        assertEquals("ergebnisKI", captor.getValue().messageName());
    }

    @Test
    void engineKurzNichtErreichbar_wirdErneutVersucht() {
        CamundaMessageClient client = Mockito.mock(CamundaMessageClient.class);
        when(client.correlate(any()))
                .thenThrow(new ProcessingException("Connection refused"))
                .thenReturn(status(503))
                .thenReturn(status(204));

        new CamundaWorkflowNotifier(client, new ObjectMapper(), 5, 1).sendeErgebnis("BK-1", ergebnis);
        verify(client, times(3)).correlate(any());
    }
}
