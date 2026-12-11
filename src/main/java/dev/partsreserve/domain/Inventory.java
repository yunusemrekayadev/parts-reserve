package dev.partsreserve.domain;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class Inventory {
    public static final List<String> CATEGORIES = List.of("mechanical", "electrical", "consumables");
    public static final List<Integer> HOLD_MINUTES = List.of(30, 120, 1440);
    public static final int MAX_STOCK = 1_000_000;

    private Inventory() {
    }

    public enum State { HELD, RELEASED, ISSUED, EXPIRED }

    public enum Outcome {
        RESERVED, RELEASED, ISSUED, RESTOCKED, EXPIRED,
        NOT_FOUND, INSUFFICIENT, INVALID, FORBIDDEN, RESOLVED, DUPLICATE, STOCK_LIMIT
    }

    public record Actor(String username, boolean stockroom) {
        public String scope() {
            return stockroom ? null : username;
        }
    }

    public record Part(long id, String sku, String englishName, String turkishName,
                       String category, String bin, int onHand, int held, int reorderLevel) {
        public int available() {
            return onHand - held;
        }

        public boolean low() {
            return available() <= reorderLevel;
        }

        public String name(String language) {
            return "tr".equals(language) ? turkishName : englishName;
        }
    }

    public record Reservation(long id, UUID requestId, long partId, int quantity, String job,
                              String requestedBy, int holdMinutes, State state, Instant createdAt,
                              Instant expiresAt, String partEnglish, String partTurkish, String sku) {
        public String partName(String language) {
            return "tr".equals(language) ? partTurkish : partEnglish;
        }

        public boolean matches(long requestedPart, Request request, Actor actor) {
            return partId == requestedPart && quantity == request.quantity()
                    && job.equals(request.job()) && requestedBy.equals(actor.username())
                    && holdMinutes == request.holdMinutes();
        }
    }

    public record Metrics(long parts, long available, long held, long low) {
    }

    public record Event(String kind, int quantity, String actor, Instant recordedAt) {
    }

    public record Request(UUID id, String job, int quantity, int holdMinutes) {
        public static Request parse(String id, String job, String quantity, String duration) {
            var uuid = UUID.fromString(id);
            var normalized = job.strip().toUpperCase(Locale.ROOT);
            var count = Integer.parseInt(quantity);
            var minutes = Integer.parseInt(duration);
            if (!normalized.matches("[A-Z0-9][A-Z0-9-]{2,31}") || count < 1 || count > 1000
                    || !HOLD_MINUTES.contains(minutes)) {
                throw new IllegalArgumentException("Invalid reservation input.");
            }
            return new Request(uuid, normalized, count, minutes);
        }

        public boolean valid() {
            return id != null && job != null && job.matches("[A-Z0-9][A-Z0-9-]{2,31}")
                    && quantity >= 1 && quantity <= 1000 && HOLD_MINUTES.contains(holdMinutes);
        }
    }
}
