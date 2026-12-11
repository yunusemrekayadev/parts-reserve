package dev.partsreserve.inventory;

import static dev.partsreserve.domain.Inventory.*;

import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {
    private final InventoryStore store;
    private final Clock clock;

    public InventoryService(InventoryStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @Transactional
    public Outcome reserve(long partId, Request request, Actor actor) {
        if (!request.valid()) {
            return Outcome.INVALID;
        }
        var part = store.part(partId, true).orElse(null);
        if (part == null) {
            return Outcome.NOT_FOUND;
        }
        var now = clock.instant();
        int available = part.available();
        for (var expired : store.dueForPart(partId, now)) {
            resolveLocked(expired, State.EXPIRED, "system", now);
            available += expired.quantity();
        }
        var existing = store.byRequest(request.id()).orElse(null);
        if (existing != null) {
            return retry(existing, partId, request, actor);
        }
        if (request.quantity() > available) {
            return Outcome.INSUFFICIENT;
        }
        var created = store.createReservation(partId, request, actor, now);
        if (created.isEmpty()) {
            return retry(store.byRequest(request.id()).orElseThrow(), partId, request, actor);
        }
        store.moveStock(partId, 0, request.quantity());
        store.record(partId, created.get(), State.HELD.name(), request.quantity(), actor.username(), now);
        return Outcome.RESERVED;
    }

    @Transactional
    public Outcome resolve(long reservationId, State desired, Actor actor) {
        if (desired != State.RELEASED && desired != State.ISSUED) {
            return Outcome.INVALID;
        }
        if (desired == State.ISSUED && !actor.stockroom()) {
            return Outcome.FORBIDDEN;
        }
        var reservation = store.reservation(reservationId).orElse(null);
        if (reservation == null) {
            return Outcome.NOT_FOUND;
        }
        if (!actor.stockroom() && !reservation.requestedBy().equals(actor.username())) {
            return Outcome.FORBIDDEN;
        }
        store.part(reservation.partId(), true).orElseThrow();
        reservation = store.reservation(reservationId).orElseThrow();
        if (reservation.state() != State.HELD) {
            return Outcome.RESOLVED;
        }
        var now = clock.instant();
        if (!reservation.expiresAt().isAfter(now)) {
            resolveLocked(reservation, State.EXPIRED, "system", now);
            return Outcome.EXPIRED;
        }
        resolveLocked(reservation, desired, actor.username(), now);
        return desired == State.ISSUED ? Outcome.ISSUED : Outcome.RELEASED;
    }

    @Transactional
    public boolean expire(long reservationId) {
        var reservation = store.reservation(reservationId).orElse(null);
        if (reservation == null || reservation.state() != State.HELD) {
            return false;
        }
        store.part(reservation.partId(), true).orElseThrow();
        reservation = store.reservation(reservationId).orElseThrow();
        var now = clock.instant();
        if (reservation.state() != State.HELD || reservation.expiresAt().isAfter(now)) {
            return false;
        }
        resolveLocked(reservation, State.EXPIRED, "system", now);
        return true;
    }

    @Transactional
    public Outcome restock(long partId, int quantity, Actor actor) {
        if (!actor.stockroom()) {
            return Outcome.FORBIDDEN;
        }
        if (quantity < 1 || quantity > 1000) {
            return Outcome.INVALID;
        }
        var part = store.part(partId, true).orElse(null);
        if (part == null) {
            return Outcome.NOT_FOUND;
        }
        if (part.onHand() + quantity > MAX_STOCK) {
            return Outcome.STOCK_LIMIT;
        }
        store.moveStock(partId, quantity, 0);
        store.record(partId, null, "RESTOCKED", quantity, actor.username(), clock.instant());
        return Outcome.RESTOCKED;
    }

    @Transactional
    public Outcome addPart(String sku, String english, String turkish, String category,
                           String bin, int reorderLevel, int initialStock, Actor actor) {
        if (!actor.stockroom()) {
            return Outcome.FORBIDDEN;
        }
        var normalizedSku = sku.strip().toUpperCase(Locale.ROOT);
        var normalizedBin = bin.strip().toUpperCase(Locale.ROOT);
        if (!normalizedSku.matches("[A-Z0-9][A-Z0-9-]{2,29}")
                || !normalizedBin.matches("[A-Z0-9][A-Z0-9-]{0,19}")
                || english.isBlank() || english.strip().length() > 100
                || turkish.isBlank() || turkish.strip().length() > 100
                || !CATEGORIES.contains(category) || reorderLevel < 0 || reorderLevel > 1000
                || initialStock < 0 || initialStock > 1000) {
            return Outcome.INVALID;
        }
        var part = store.createPart(normalizedSku, english.strip(), turkish.strip(), category,
                normalizedBin, reorderLevel, initialStock);
        if (part.isEmpty()) {
            return Outcome.DUPLICATE;
        }
        if (initialStock > 0) {
            store.record(part.get(), null, "RESTOCKED", initialStock, actor.username(), clock.instant());
        }
        return Outcome.RESTOCKED;
    }

    private Outcome retry(Reservation existing, long partId, Request request, Actor actor) {
        if (!existing.matches(partId, request, actor)) {
            return Outcome.DUPLICATE;
        }
        return existing.state() == State.HELD ? Outcome.RESERVED : Outcome.RESOLVED;
    }

    private void resolveLocked(Reservation reservation, State state, String actor, Instant now) {
        store.resolve(reservation.id(), state, now);
        store.moveStock(reservation.partId(), state == State.ISSUED ? -reservation.quantity() : 0,
                -reservation.quantity());
        store.record(reservation.partId(), reservation.id(), state.name(), reservation.quantity(), actor, now);
    }
}
