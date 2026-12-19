package de.werkmundo.ai.infrastructure.auth;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ArcContainer;
import io.quarkus.arc.InstanceHandle;

import jakarta.enterprise.context.RequestScoped;

/**
 * Authorization-Header des eingehenden Aufrufs (z. B. das Token des Handwerkers, das der
 * offer-service im Direktmodus mitschickt, oder das technische Token der process-api). Wird an
 * den catalog-service weitergereicht, wenn kein eigenes technisches Token aktiv ist - der
 * catalog-service sucht dann im Katalog dieses Nutzers bzw. (Rolle process-engine) im Katalog
 * aus {@code X-Handwerker-Id}.
 *
 * <p><b>Hintergrund-Threads:</b> Die KI-Verarbeitung laeuft im {@code ManagedExecutor} weiter,
 * nachdem der Request (z.B. mit 202) beendet ist. Der Request-Kontext ist dann zerstoert und das
 * Bean nicht mehr lesbar. Deshalb uebernimmt {@link AuthorizationContextProvider} den Header beim
 * Abgeben einer Aufgabe in einen {@link ThreadLocal} des ausfuehrenden Threads.
 */
@RequestScoped
public class IncomingAuthorization {

    private static final ThreadLocal<String> HINTERGRUND = new ThreadLocal<>();

    private String header;

    public String header() {
        return header;
    }

    void set(String header) {
        this.header = header == null || header.isBlank() ? null : header;
    }

    /**
     * Header des aktuellen Aufrufs: im Hintergrund-Thread die mitgegebene Kopie, sonst aus dem
     * aktiven Request. {@code null}, wenn es keinen gibt.
     */
    public static String aktuellerHeader() {
        String kopie = HINTERGRUND.get();
        if (kopie != null) {
            return kopie;
        }
        try {
            ArcContainer container = Arc.container();
            if (container == null || !container.requestContext().isActive()) {
                return null;
            }
            // Handle bewusst nicht schliessen: close() wuerde das Request-Bean zerstoeren.
            InstanceHandle<IncomingAuthorization> handle = container.instance(IncomingAuthorization.class);
            return handle.isAvailable() ? handle.get().header() : null;
        } catch (RuntimeException e) {
            // Kontext waehrenddessen beendet o.ae.: dann eben ohne weitergereichtes Token.
            return null;
        }
    }

    /** Setzt die Kopie fuer den aktuellen Thread und liefert den bisherigen Wert (zum Zuruecksetzen). */
    static String setzeFuerThread(String header) {
        String vorher = HINTERGRUND.get();
        if (header == null) {
            HINTERGRUND.remove();
        } else {
            HINTERGRUND.set(header);
        }
        return vorher;
    }
}
