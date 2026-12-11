package dev.partsreserve.inventory;

import static dev.partsreserve.domain.Inventory.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InventoryStore {
    private static final String PART_COLUMNS = "id, sku, name_en, name_tr, category, bin, on_hand, held, reorder_level";
    private static final String RESERVATION_SELECT = """
            SELECT r.id, r.request_id, r.part_id, r.quantity, r.job_ref, r.requested_by, r.hold_minutes, r.state,
                   r.created_at, r.expires_at, p.name_en, p.name_tr, p.sku
            FROM reservations r JOIN parts p ON p.id = r.part_id
            """;
    private final JdbcClient sql;

    public InventoryStore(JdbcClient sql) {
        this.sql = sql;
    }

    public List<Part> parts(String category, String search) {
        return sql.sql("""
                SELECT %s FROM parts
                WHERE (:category IS NULL OR category = :category)
                AND (:search = '' OR position(lower(:search) in lower(concat_ws(' ', sku, name_en, name_tr, bin))) > 0)
                ORDER BY id LIMIT 100
                """.formatted(PART_COLUMNS))
                .param("category", category, Types.VARCHAR)
                .param("search", search)
                .query(InventoryStore::readPart).list();
    }

    public Optional<Part> part(long id, boolean lock) {
        return sql.sql("SELECT " + PART_COLUMNS + " FROM parts WHERE id = :id" + (lock ? " FOR UPDATE" : ""))
                .param("id", id).query(InventoryStore::readPart).optional();
    }

    public Optional<Long> partBySku(String sku) {
        return sql.sql("SELECT id FROM parts WHERE sku = :sku").param("sku", sku).query(Long.class).optional();
    }

    public Metrics metrics() {
        return sql.sql("""
                SELECT count(*), coalesce(sum(on_hand - held), 0), coalesce(sum(held), 0),
                       count(*) FILTER (WHERE on_hand - held <= reorder_level) FROM parts
                """).query((row, index) -> new Metrics(row.getLong(1), row.getLong(2),
                        row.getLong(3), row.getLong(4))).single();
    }

    public List<Reservation> reservations(String owner, State state, int limit) {
        return sql.sql(RESERVATION_SELECT + """
                WHERE (:owner IS NULL OR r.requested_by = :owner) AND (:state IS NULL OR r.state = :state)
                ORDER BY r.id DESC LIMIT :limit
                """).param("owner", owner, Types.VARCHAR)
                .param("state", state == null ? null : state.name(), Types.VARCHAR)
                .param("limit", limit).query(InventoryStore::readReservation).list();
    }

    public Optional<Reservation> reservation(long id) {
        return sql.sql(RESERVATION_SELECT + "WHERE r.id = :id")
                .param("id", id).query(InventoryStore::readReservation).optional();
    }

    public Optional<Reservation> byRequest(UUID requestId) {
        return sql.sql(RESERVATION_SELECT + "WHERE r.request_id = :requestId")
                .param("requestId", requestId).query(InventoryStore::readReservation).optional();
    }

    public List<Reservation> dueForPart(long partId, Instant now) {
        return sql.sql(RESERVATION_SELECT + """
                WHERE r.part_id = :partId AND r.state = 'HELD' AND r.expires_at <= :now
                ORDER BY r.id
                """).param("partId", partId).param("now", atUtc(now))
                .query(InventoryStore::readReservation).list();
    }

    public List<Long> due(Instant now) {
        return sql.sql("""
                SELECT id FROM reservations WHERE state = 'HELD' AND expires_at <= :now
                ORDER BY expires_at, id LIMIT 200
                """).param("now", atUtc(now)).query(Long.class).list();
    }

    public List<Event> history(long partId) {
        return sql.sql("""
                SELECT kind, quantity, actor, recorded_at FROM inventory_events
                WHERE part_id = :partId ORDER BY id DESC LIMIT 25
                """).param("partId", partId).query((row, index) ->
                new Event(row.getString(1), row.getInt(2), row.getString(3), instant(row, 4))).list();
    }

    public Optional<Long> createPart(String sku, String english, String turkish, String category,
                                     String bin, int reorderLevel, int stock) {
        return sql.sql("""
                INSERT INTO parts (sku, name_en, name_tr, category, bin, reorder_level, on_hand)
                VALUES (:sku, :english, :turkish, :category, :bin, :reorder, :stock)
                ON CONFLICT (sku) DO NOTHING RETURNING id
                """).param("sku", sku).param("english", english).param("turkish", turkish)
                .param("category", category).param("bin", bin).param("reorder", reorderLevel)
                .param("stock", stock).query(Long.class).optional();
    }

    public Optional<Long> createReservation(long partId, Request request, Actor actor, Instant now) {
        return sql.sql("""
                INSERT INTO reservations (request_id, part_id, quantity, job_ref, requested_by, hold_minutes,
                                          state, created_at, expires_at)
                VALUES (:requestId, :partId, :quantity, :job, :actor, :duration, 'HELD', :now, :expiry)
                ON CONFLICT (request_id) DO NOTHING RETURNING id
                """).param("requestId", request.id()).param("partId", partId).param("quantity", request.quantity())
                .param("job", request.job()).param("actor", actor.username()).param("duration", request.holdMinutes())
                .param("now", atUtc(now)).param("expiry", atUtc(now.plusSeconds(request.holdMinutes() * 60L)))
                .query(Long.class).optional();
    }

    public void moveStock(long partId, int onHandChange, int heldChange) {
        sql.sql("""
                UPDATE parts SET on_hand = on_hand + :onHandChange, held = held + :heldChange
                WHERE id = :partId
                """).param("onHandChange", onHandChange).param("heldChange", heldChange)
                .param("partId", partId).update();
    }

    public void resolve(long reservationId, State state, Instant now) {
        sql.sql("""
                UPDATE reservations SET state = :state, resolved_at = :now WHERE id = :id
                """).param("state", state.name()).param("now", atUtc(now)).param("id", reservationId).update();
    }

    public void record(long partId, Long reservationId, String kind, int quantity, String actor, Instant at) {
        sql.sql("""
                INSERT INTO inventory_events (part_id, reservation_id, kind, quantity, actor, recorded_at)
                VALUES (:partId, :reservationId, :kind, :quantity, :actor, :at)
                """).param("partId", partId).param("reservationId", reservationId, Types.BIGINT)
                .param("kind", kind).param("quantity", quantity).param("actor", actor)
                .param("at", atUtc(at)).update();
    }

    private static Part readPart(ResultSet row, int index) throws SQLException {
        return new Part(row.getLong(1), row.getString(2), row.getString(3), row.getString(4),
                row.getString(5), row.getString(6), row.getInt(7), row.getInt(8), row.getInt(9));
    }

    private static Reservation readReservation(ResultSet row, int index) throws SQLException {
        return new Reservation(row.getLong(1), row.getObject(2, UUID.class), row.getLong(3), row.getInt(4),
                row.getString(5), row.getString(6), row.getInt(7), State.valueOf(row.getString(8)),
                instant(row, 9), instant(row, 10), row.getString(11), row.getString(12), row.getString(13));
    }

    private static Instant instant(ResultSet row, int index) throws SQLException {
        return row.getObject(index, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime atUtc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
