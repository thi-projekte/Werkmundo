package de.werkmundo.ai.infrastructure.auth;

import org.eclipse.microprofile.context.spi.ThreadContextProvider;
import org.eclipse.microprofile.context.spi.ThreadContextSnapshot;

import java.util.Map;

/**
 * Gibt den eingehenden Authorization-Header an Aufgaben im {@code ManagedExecutor} weiter
 * (MicroProfile Context Propagation, registriert in
 * {@code META-INF/services/org.eclipse.microprofile.context.spi.ThreadContextProvider}).
 *
 * <p>Der Header wird beim Abgeben der Aufgabe gelesen - solange der Request noch laeuft - und
 * im ausfuehrenden Thread als Kopie gesetzt. Ohne das ging das Token im Process-Engine-Pfad
 * (202 sofort, Verarbeitung danach) verloren: der catalog-service antwortete 401, die Suche lieferte
 * still "kein Treffer" und das Angebot hatte keine Katalogartikel/Preise.
 */
public class AuthorizationContextProvider implements ThreadContextProvider {

    static final String TYPE = "Werkmundo-Authorization";

    @Override
    public ThreadContextSnapshot currentContext(Map<String, String> props) {
        String header = IncomingAuthorization.aktuellerHeader();
        return snapshot(header);
    }

    @Override
    public ThreadContextSnapshot clearedContext(Map<String, String> props) {
        return snapshot(null);
    }

    @Override
    public String getThreadContextType() {
        return TYPE;
    }

    private static ThreadContextSnapshot snapshot(String header) {
        return () -> {
            String vorher = IncomingAuthorization.setzeFuerThread(header);
            return () -> IncomingAuthorization.setzeFuerThread(vorher);
        };
    }
}
