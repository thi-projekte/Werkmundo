package de.werkmundo.offer.offer;

import de.werkmundo.offer.user.UserServiceClient;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.WebApplicationException;
import org.eclipse.microprofile.rest.client.inject.RestClient;

@ApplicationScoped
public class OfferSnapshotCapture {
    @Inject @RestClient UserServiceClient users;

    public void capture(Offer offer) {
        if (offer.snapshot != null) return;
        Long customerId;
        try {
            customerId = Long.valueOf(offer.customerId);
        } catch (NumberFormatException exception) {
            throw new WebApplicationException("Dem Angebot fehlt eine gültige Kundenreferenz", 422);
        }
        var customer = users.getCustomer(customerId);
        if (customer == null || !customerId.equals(customer.id)) {
            throw new WebApplicationException("Die Kundendaten des Angebots konnten nicht geladen werden", 422);
        }
        offer.snapshot = OfferSnapshot.from(offer, customer);
    }
}
