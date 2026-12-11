# Parts Reserve

Parts Reserve helps workshops set aside shared spare parts before work begins. Planners create holds against work orders, and stockroom staff manage catalog entries, receive stock, and issue reserved parts. The responsive interface supports Turkish and English. This is Project 12 of the web portfolio.

## Screenshots

| Stockroom inventory board | Part details and reservation | Turkish mobile reservations |
| --- | --- | --- |
| [![English inventory board](docs/screenshots/inventory-en.png)](docs/screenshots/inventory-en.png) | [![English part detail](docs/screenshots/part-en.png)](docs/screenshots/part-en.png) | [![Turkish mobile reservations](docs/screenshots/reservations-tr-mobile.png)](docs/screenshots/reservations-tr-mobile.png) |

## Features

- Search by part name, SKU, or bin. Filter by category and see available quantities and reorder thresholds.
- Hold parts for a work order for 30 minutes, two hours, or 24 hours.
- Release an unused hold, issue parts from physical stock, or let an expired hold return to availability.
- Keep stockroom-only access to issuing stock, adding catalog entries, and receiving stock. Planners can view and release their own reservations.
- Record inventory changes with their actor, timestamp, and quantity.

## Stack and architecture

| Technology | Role |
| --- | --- |
| Java 25 and Spring Boot 4.2 | Application services, scheduling, configuration, and HTTP request handling |
| Thymeleaf and Spring Security | Localized server-rendered views, staff sessions, role enforcement, and CSRF protection |
| PostgreSQL 17, Spring JDBC, and Flyway | Transactional stock updates, explicit row locks, parameterized queries, and migrations |
| JUnit, JaCoCo, Playwright, and axe | Validation, database concurrency, coverage, and browser accessibility tests |
| Docker Compose and GitHub Actions | Repeatable local setup and verification for each branch |

```mermaid
flowchart LR
    User["Planner or stockroom staff"] --> Security["Spring Security"]
    Security --> Web["Spring MVC and Thymeleaf"]
    Web --> Service["Inventory service"]
    Worker["Expiry worker"] --> Service
    Service --> JDBC["JDBC repository"]
    JDBC --> PG[("PostgreSQL")]
```

Physical stock and held quantities are stored on the part row. Available stock is physical stock minus held quantity. Every stock-changing operation acquires the same part-row lock before changing quantities or resolving a reservation. A stock change and its audit event commit together.

The scheduled worker checks expired holds every 15 seconds. Creating a new reservation also reconciles overdue holds for that part while holding its row lock. A repeated form submission carries a unique request ID, so an accepted request does not reserve the same stock twice.

## Database schema

```mermaid
erDiagram
    PARTS ||--o{ RESERVATIONS : has
    PARTS ||--o{ INVENTORY_EVENTS : records
    RESERVATIONS o|--o{ INVENTORY_EVENTS : explains
    PARTS {
      bigint id PK
      string sku UK
      string name_en
      string name_tr
      string category
      string bin
      int on_hand
      int held
      int reorder_level
    }
    RESERVATIONS {
      bigint id PK
      uuid request_id UK
      bigint part_id FK
      int quantity
      string job_ref
      string requested_by
      string state
      int hold_minutes
      datetime created_at
      datetime expires_at
      datetime resolved_at
    }
    INVENTORY_EVENTS {
      bigint id PK
      bigint part_id FK
      bigint reservation_id FK
      string kind
      int quantity
      string actor
      datetime recorded_at
    }
```

[Flyway’s initial migration](src/main/resources/db/migration/V1__inventory_and_reservations.sql) creates the tables, limits quantities, prevents held stock from exceeding physical stock, and indexes active holds for expiry. Each reservation can record a given event type once.

## Project layout

```text
parts-reserve/
├── .github/workflows/verify.yml
├── docs/screenshots/
├── scripts/
├── src/main/
│   ├── java/dev/partsreserve/
│   │   ├── domain/
│   │   ├── inventory/
│   │   └── web/
│   └── resources/
│       ├── db/migration/
│       ├── static/assets/
│       └── templates/
├── src/test/
├── tests/browser/
├── compose.yml
├── Dockerfile
├── package.json
└── pom.xml
```

## Local setup

Install Docker with Compose. Install Node.js 24 or newer to run browser tests. Run the following from Bash or Git Bash in a fresh checkout.

```bash
printf 'POSTGRES_PASSWORD=%s\nPLANNER_PASSWORD=%s\nSTOCKROOM_PASSWORD=%s\nPARTS_DEMO=true\n' "$(openssl rand -hex 24)" "$(openssl rand -hex 24)" "$(openssl rand -hex 24)" > .env
docker compose up --build -d --wait
```

Open the [English sign-in](http://127.0.0.1:4199/en/login) or [Turkish sign-in](http://127.0.0.1:4199/tr/login). Sign in as `planner` using `PLANNER_PASSWORD` or as `stockroom` using `STOCKROOM_PASSWORD` from `.env`. Demo fixtures are fictional. The PostgreSQL named volume persists across `docker compose down`.

For private use, leave `PARTS_DEMO=false` before initializing the database. The two configured staff credentials are held in environment variables and hashed with BCrypt when the app starts. For hosted use, enable `PARTS_SECURE_COOKIES=true` over HTTPS and supply secrets through the hosting environment. The main Compose configuration binds the demo to loopback.

## Tests

```bash
docker compose --profile verify run --rm --no-deps --build verify
npm ci
npx playwright install chromium
npm run test:e2e
npm run screenshots
```

JUnit runs against PostgreSQL in an isolated temporary schema and verifies concurrent allocation, rollback, role checks, idempotency, and expiration. JaCoCo enforces 65% line coverage for domain and inventory code and saves its report to `TestResults/jacoco.xml`. Playwright exercises the inventory board, staff roles, Turkish mobile navigation, and an end-to-end reserve, issue, and release flow. Run browser tests against demo data because they create a sample catalog entry. Set `PARTS_TEST_URL` to target a different demo instance.

GitHub Actions validates `main`, `dev`, and `test`, attaches the verified Docker image and coverage report to each run, and records the validated revision in its matching GitHub Environment. The demo runs locally through Docker Compose.

## Roadmap

- Multiple workshops and storage locations.
- Staff invitations and single sign-on.
- Barcode scanning and serialized parts tracking.

## Assets and license

The workshop photo was created with the built-in image generation tool and is stored at [`src/main/resources/static/assets/images/stockroom.webp`](src/main/resources/static/assets/images/stockroom.webp). DM Sans is bundled under the [SIL Open Font License](src/main/resources/static/assets/fonts/DM-Sans-LICENSE.txt).

<details>
<summary>Stockroom image generation prompt</summary>

> Photorealistic wide editorial photograph for a modern workshop parts reservation dashboard. A clean industrial spare-parts stockroom with shelves of amber and charcoal storage bins. In the right half, a close waist-level view of a technician in dark workwear setting a steel ball bearing in a small organized parts tray on a workbench. Show one natural hand resting on the bearing, realistic machining texture, soft sidelight, muted charcoal and warm amber tones. Eye-level documentary framing, wide banner crop, the tray and hand in the right-center safe area, and soft shelves in the background. No text, no readable labels, no logos, no watermark.

</details>

The code is released under the [MIT License](LICENSE).
