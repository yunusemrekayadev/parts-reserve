package dev.partsreserve.inventory;

import static dev.partsreserve.domain.Inventory.*;
import static org.assertj.core.api.Assertions.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "parts.demo=false", "parts.expiry.enabled=false",
        "parts.planner-password=example-test-planner-42", "parts.stockroom-password=example-test-stockroom-56",
        "server.servlet.session.cookie.secure=false"
})
class InventoryWorkflowTest {
    private static final String SCHEMA = "parts_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final String URL = "jdbc:postgresql://" +
            System.getenv().getOrDefault("PARTS_TEST_DB_HOST", "localhost") + ":5432/parts_reserve";
    private static final String PASSWORD = System.getenv().getOrDefault("PARTS_TEST_DB_PASSWORD", "");
    private static final Actor STOCKROOM = new Actor("stockroom", true);
    private static final Actor PLANNER = new Actor("planner", false);

    @Autowired InventoryStore store;
    @Autowired InventoryService service;
    @Autowired TestClock clock;
    @LocalServerPort int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> URL + "?currentSchema=" + SCHEMA);
        registry.add("spring.datasource.username", () -> "parts");
        registry.add("spring.datasource.password", () -> PASSWORD);
        registry.add("spring.flyway.schemas", () -> SCHEMA);
    }

    @AfterAll
    static void removeTestSchema() throws SQLException {
        try (var db = DriverManager.getConnection(URL, "parts", PASSWORD); var statement = db.createStatement()) {
            statement.execute("DROP SCHEMA IF EXISTS " + SCHEMA + " CASCADE");
        }
    }

    @Test
    void reservationReleaseHandoffAndInventoryHistoryAreConsistent() {
        long part = part("FLOW", 8);
        var released = request(2);
        var issued = request(3);
        assertThat(service.reserve(part, released, PLANNER)).isEqualTo(Outcome.RESERVED);
        assertThat(service.reserve(part, issued, PLANNER)).isEqualTo(Outcome.RESERVED);
        assertThat(store.part(part, false).orElseThrow().available()).isEqualTo(3);
        var releasedId = store.byRequest(released.id()).orElseThrow().id();
        var issuedId = store.byRequest(issued.id()).orElseThrow().id();
        assertThat(service.resolve(issuedId, State.ISSUED, PLANNER)).isEqualTo(Outcome.FORBIDDEN);
        assertThat(service.resolve(releasedId, State.RELEASED, new Actor("another", false))).isEqualTo(Outcome.FORBIDDEN);
        assertThat(service.resolve(releasedId, State.RELEASED, PLANNER)).isEqualTo(Outcome.RELEASED);
        assertThat(service.resolve(issuedId, State.ISSUED, STOCKROOM)).isEqualTo(Outcome.ISSUED);
        assertThat(service.resolve(issuedId, State.ISSUED, STOCKROOM)).isEqualTo(Outcome.RESOLVED);
        assertThat(store.part(part, false).orElseThrow().onHand()).isEqualTo(5);
        assertThat(store.part(part, false).orElseThrow().held()).isZero();
        assertThat(store.history(part)).extracting(Event::kind)
                .containsExactly("ISSUED", "RELEASED", "HELD", "HELD", "RESTOCKED");
    }

    @Test
    void concurrentRequestsCannotBothTakeTheLastUnit() throws Exception {
        long part = part("RACE", 1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            java.util.concurrent.Callable<Outcome> book = () -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Concurrent reservation did not start.");
                }
                return service.reserve(part, request(1), PLANNER);
            };
            var first = executor.submit(book);
            var second = executor.submit(book);
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(java.util.List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(Outcome.RESERVED, Outcome.INSUFFICIENT);
        }
        assertThat(store.part(part, false).orElseThrow().held()).isEqualTo(1);
        assertThat(store.history(part)).extracting(Event::kind).containsExactly("HELD", "RESTOCKED");
    }

    @Test
    void expiredHoldIsReleasedWhenANewReservationNeedsStock() {
        long part = part("DEADLINE", 3);
        var first = request(3);
        assertThat(service.reserve(part, first, PLANNER)).isEqualTo(Outcome.RESERVED);
        clock.advanceSeconds(30 * 60);
        var next = request(2);
        assertThat(service.reserve(part, next, PLANNER)).isEqualTo(Outcome.RESERVED);
        assertThat(store.byRequest(first.id()).orElseThrow().state()).isEqualTo(State.EXPIRED);
        assertThat(store.part(part, false).orElseThrow().available()).isEqualTo(1);
        assertThat(store.history(part)).extracting(Event::kind)
                .containsExactly("HELD", "EXPIRED", "HELD", "RESTOCKED");
    }

    @Test
    void expiryWorkerIsIdempotentAndExpiredHoldsCannotBeIssued() {
        long part = part("SWEEP", 4);
        var first = request(2);
        assertThat(service.reserve(part, first, PLANNER)).isEqualTo(Outcome.RESERVED);
        long firstId = store.byRequest(first.id()).orElseThrow().id();
        assertThat(service.expire(firstId)).isFalse();
        clock.advanceSeconds(30 * 60);
        var worker = new ExpiryWorker(store, service, clock);
        worker.releaseExpiredReservations();
        worker.releaseExpiredReservations();
        assertThat(service.resolve(firstId, State.ISSUED, STOCKROOM)).isEqualTo(Outcome.RESOLVED);
        assertThat(store.part(part, false).orElseThrow().available()).isEqualTo(4);
        assertThat(store.history(part)).extracting(Event::kind).containsExactly("EXPIRED", "HELD", "RESTOCKED");

        var later = request(1);
        service.reserve(part, later, PLANNER);
        clock.advanceSeconds(30 * 60);
        assertThat(service.resolve(store.byRequest(later.id()).orElseThrow().id(), State.ISSUED, STOCKROOM))
                .isEqualTo(Outcome.EXPIRED);
        assertThat(store.part(part, false).orElseThrow().onHand()).isEqualTo(4);
    }

    @Test
    void requestTokensAreIdempotentAndCannotBeReusedForDifferentInput() {
        long part = part("KEY", 4);
        var original = request(2);
        assertThat(service.reserve(part, original, PLANNER)).isEqualTo(Outcome.RESERVED);
        assertThat(service.reserve(part, original, PLANNER)).isEqualTo(Outcome.RESERVED);
        assertThat(service.reserve(part, new Request(original.id(), "WO-OTHER", 2, 30), PLANNER))
                .isEqualTo(Outcome.DUPLICATE);
        assertThat(store.part(part, false).orElseThrow().held()).isEqualTo(2);
        assertThat(store.history(part)).extracting(Event::kind).containsExactly("HELD", "RESTOCKED");
    }

    @Test
    void failedAuditWriteRollsBackInventoryUpdateAndRoleRestrictionsHold() {
        long part = part("ATOMIC", 4);
        assertThat(service.restock(part, 5, PLANNER)).isEqualTo(Outcome.FORBIDDEN);
        assertThatThrownBy(() -> service.restock(part, 5, new Actor("oversize".repeat(20), true)))
                .isInstanceOf(DataAccessException.class);
        assertThat(store.part(part, false).orElseThrow().onHand()).isEqualTo(4);
        assertThat(service.restock(part, 5, STOCKROOM)).isEqualTo(Outcome.RESTOCKED);
        assertThat(store.part(part, false).orElseThrow().onHand()).isEqualTo(9);
    }

    @Test
    void catalogFiltersAndReservationScopesUsePersistedRows() {
        long part = part("FILTER", 3);
        var request = request(2);
        service.reserve(part, request, PLANNER);
        assertThat(store.parts("mechanical", "FILTER")).extracting(Part::id).containsExactly(part);
        assertThat(store.parts("electrical", "FILTER")).isEmpty();
        assertThat(store.reservations("another", null, 100)).isEmpty();
        assertThat(store.reservations(PLANNER.scope(), State.HELD, 100))
                .extracting(Reservation::requestId).contains(request.id());
        assertThat(store.metrics().parts()).isGreaterThan(0);
        assertThat(service.addPart("filter", "Part", "Parça", "mechanical", "A1", 3, 5, STOCKROOM))
                .isEqualTo(Outcome.DUPLICATE);
    }

    @Test
    void healthChecksDatabaseAndAnonymousVisitorsRedirectToLocalizedSignIn() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            var health = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/healthz")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(health.statusCode()).isEqualTo(200);
            assertThat(health.body()).isEqualTo("{\"status\":\"ok\"}");
            var restricted = client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/tr/reservations")).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(restricted.statusCode()).isEqualTo(302);
            assertThat(restricted.headers().firstValue("location")).contains("/tr/login");
        }
    }

    private long part(String sku, int count) {
        assertThat(service.addPart(sku, "Test bearing", "Test rulmanı", "mechanical", "A1", 2, count, STOCKROOM))
                .isEqualTo(Outcome.RESTOCKED);
        return store.partBySku(sku).orElseThrow();
    }

    private static Request request(int quantity) {
        return new Request(UUID.randomUUID(), "WO-TEST", quantity, 30);
    }

    @TestConfiguration
    static class TimeConfiguration {
        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    static class TestClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-02T08:00:00Z"));

        void advanceSeconds(long seconds) {
            now.updateAndGet(instant -> instant.plusSeconds(seconds));
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now.get(), zone); }
        @Override public Instant instant() { return now.get(); }
    }
}
