CREATE TABLE parts (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sku varchar(30) NOT NULL UNIQUE,
    name_en varchar(100) NOT NULL,
    name_tr varchar(100) NOT NULL,
    category varchar(20) NOT NULL CHECK (category IN ('mechanical', 'electrical', 'consumables')),
    bin varchar(20) NOT NULL,
    on_hand integer NOT NULL DEFAULT 0 CHECK (on_hand BETWEEN 0 AND 1000000),
    held integer NOT NULL DEFAULT 0 CHECK (held >= 0 AND held <= on_hand),
    reorder_level integer NOT NULL DEFAULT 5 CHECK (reorder_level BETWEEN 0 AND 1000000)
);

CREATE TABLE reservations (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    request_id uuid NOT NULL UNIQUE,
    part_id bigint NOT NULL REFERENCES parts(id),
    quantity integer NOT NULL CHECK (quantity BETWEEN 1 AND 1000),
    job_ref varchar(32) NOT NULL,
    requested_by varchar(80) NOT NULL,
    hold_minutes integer NOT NULL CHECK (hold_minutes IN (30, 120, 1440)),
    state varchar(12) NOT NULL CHECK (state IN ('HELD', 'RELEASED', 'ISSUED', 'EXPIRED')),
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    resolved_at timestamptz,
    CHECK ((state = 'HELD' AND resolved_at IS NULL) OR (state <> 'HELD' AND resolved_at IS NOT NULL))
);

CREATE INDEX reservations_pending_expiry ON reservations(expires_at, id) WHERE state = 'HELD';
CREATE INDEX reservations_part_expiry ON reservations(part_id, expires_at, id) WHERE state = 'HELD';
CREATE INDEX reservations_by_owner ON reservations(requested_by, id DESC);

CREATE TABLE inventory_events (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    part_id bigint NOT NULL REFERENCES parts(id),
    reservation_id bigint REFERENCES reservations(id),
    kind varchar(12) NOT NULL CHECK (kind IN ('HELD', 'RELEASED', 'ISSUED', 'EXPIRED', 'RESTOCKED')),
    quantity integer NOT NULL CHECK (quantity BETWEEN 1 AND 1000000),
    actor varchar(80) NOT NULL,
    recorded_at timestamptz NOT NULL,
    CHECK ((kind = 'RESTOCKED' AND reservation_id IS NULL) OR (kind <> 'RESTOCKED' AND reservation_id IS NOT NULL))
);

CREATE INDEX inventory_events_part ON inventory_events(part_id, id DESC);
CREATE UNIQUE INDEX inventory_event_once ON inventory_events(reservation_id, kind) WHERE reservation_id IS NOT NULL;
