# Catalog Command Service

This is the write side of the menu platform. It owns restaurant chains, shared menus, outlets, menu items, schedules, modifiers, and bundles. When an administrator changes a menu, this service validates the request, saves the new Catalog state in PostgreSQL, and records a durable event for the Effective Menu Service to consume later.

I built it to explore a difficult part of restaurant-chain catalog design: one burger can be shared by many outlets, while each outlet may still need its own price, availability, visibility, schedule, or seasonal rule. This is a deliberately bounded implementation of that problem, not a claim to reproduce Delivery Hero's global catalog platform.

## The idea in one example

Imagine a chain with 200 outlets selling the same Classic Burger.

- The chain changes the base price from `10` to `12`.
- One outlet keeps a local lunch price of `9`.
- Another outlet sells the burger only on weekdays from 11:00 to 14:00.
- A third outlet adds the burger to a fixed-price meal bundle.

The Catalog Service keeps the source data and rules. It does **not** build customer responses by joining another service's database. Instead, it publishes versioned changes, and the Effective Menu Service owns the customer-facing projection.

```text
Admin request
  -> Catalog PostgreSQL                 source of truth
  -> transactional outbox               durable delivery intent
  -> Kafka
  -> Effective Menu Service             customer-read projection
```

## What I chose to make reliable

### A database change is not committed without its delivery intent

The awkward failure case is simple: PostgreSQL accepts a price change, then the process dies before it tells Kafka. The write side and customer menu can now disagree forever.

Transactional command methods solve this by saving the business change and calling [`CatalogEventOutboxWriter`](src/main/java/com/vishesh/foodcatalog/catalog/event/application/CatalogEventOutboxWriter.java) before the transaction commits. The writer serializes the event into an outbox row. If that write fails, the command rolls back too.

This does not claim exactly-once delivery. It deliberately chooses a safer at-least-once design: Kafka may see a duplicate if it accepted an event just before the service failed to mark the outbox row as published. The read side is built to reject duplicates.

Useful places to inspect:

- [`CatalogEventOutboxWriter`](src/main/java/com/vishesh/foodcatalog/catalog/event/application/CatalogEventOutboxWriter.java)
- [`MenuItemService`](src/main/java/com/vishesh/foodcatalog/catalog/application/MenuItemService.java)
- [`OutletActivationRollbackIntegrationTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletActivationRollbackIntegrationTest.java)

### Kafka being down should delay a change, not lose it

[`OutboxDeliveryWorker`](src/main/java/com/vishesh/foodcatalog/catalog/event/delivery/OutboxDeliveryWorker.java) claims pending outbox work. [`OutboxDeliveryService`](src/main/java/com/vishesh/foodcatalog/catalog/event/delivery/OutboxDeliveryService.java) waits for Kafka producer acknowledgement before calling an event published.

If publishing fails, the event remains durable. The default setup allows up to five failed delivery attempts, uses an increasing delay between retries, and moves the event to Catalog's `DLQ` status after the limit. A stuck `PROCESSING` claim is recoverable. [`OutboxEventReplayService`](src/main/java/com/vishesh/foodcatalog/catalog/event/application/OutboxEventReplayService.java) lets an operator create a new pending attempt while keeping the original event as history.

This is intentionally operationally explicit: a dead-lettered business event is visible for investigation, not silently retried forever or "fixed" by guesswork.

### Two administrators should not overwrite each other by accident

Changing resources use an `expectedVersion`. If an admin edits an old representation of an item or outlet, the service rejects it rather than quietly overwriting a newer change. The successful change advances the aggregate version, and that version travels with the event.

For outlet activation, this matters twice: the request must be based on the current outlet version, and an already-active outlet returns successfully without producing a second initialization event. That makes a client retry safe.

See [`OutletService`](src/main/java/com/vishesh/foodcatalog/catalog/application/OutletService.java), [`OutletServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletServiceTest.java), and [`OutletActivationApiIntegrationTest`](src/test/java/com/vishesh/foodcatalog/catalog/api/OutletActivationApiIntegrationTest.java).

### Shared menus stay shared; local decisions stay local

[`DefaultEffectiveMenuResolver`](src/main/java/com/vishesh/foodcatalog/catalog/effective/application/DefaultEffectiveMenuResolver.java) starts with the chain value and applies only the fields an outlet actually overrides. A local price does not copy or mutate the shared item. A base item hidden by the chain remains hidden even if an outlet tries to make it visible.

This creates more resolution logic than copying every shared item into every outlet, but it preserves one authoritative base menu and stops one outlet from leaking its changes to another.

### A new outlet gets a complete starting menu

An ordinary price-only event cannot create a customer menu for a brand-new outlet. The outlet has no snapshot yet.

Outlets therefore begin as `DRAFT`. [`OutletService.activateOutlet`](src/main/java/com/vishesh/foodcatalog/catalog/application/OutletService.java) verifies the outlet and assigned menu group, asks [`OutletMenuInitializationAssembler`](src/main/java/com/vishesh/foodcatalog/catalog/application/OutletMenuInitializationAssembler.java) to construct a complete resolved menu, marks the outlet `ACTIVE`, and saves one `OUTLET_MENU_INITIALIZED` outbox event in the same transaction.

That event carries the data needed to start the read model: resolved shared and local values, schedules, seasonal availability, modifiers, and bundle data. A failed outbox save leaves the outlet draft.

## Menu behaviour supported here

| Concern | Behaviour |
|---|---|
| Shared menu | Base items belong to a menu group and are resolved per outlet. |
| Outlet override | Price, availability, and visibility can be overridden sparsely. |
| Weekly schedules | Base windows are inherited unless an outlet overrides a particular weekday. |
| Seasonal availability | An outlet or base item can have a date range. |
| Modifiers | A product can have atomic options with their own price deltas. |
| Bundles | A fixed-price bundle contains ordered, quantified children; graph rules are validated. |
| Archived items | They are excluded from first-menu initialization and emitted state is handled by the read side. |

The services that own these rules are covered by focused tests such as [`MenuItemScheduleServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/MenuItemScheduleServiceTest.java), [`MenuItemSeasonalAvailabilityServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/MenuItemSeasonalAvailabilityServiceTest.java), [`ModifierConfigurationServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/ModifierConfigurationServiceTest.java), and [`BundleCompositionServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleCompositionServiceTest.java).

## A small reconciliation tool, not a magic consistency oracle

The reconciliation endpoint is useful when investigating drift:

```text
GET /api/v1/reconciliation/menu-items/{menuItemId}/outlets/{outletId}
```

It compares a Catalog item's stored fields with Effective Menu's internal item response and reports `MATCH`, `MISSING_SNAPSHOT`, `STALE_SNAPSHOT`, or `FIELD_MISMATCH`.

It is intentionally narrow. It is not yet a full oracle for resolved outlet overrides, schedules, seasons, modifiers, or bundle correctness, and it does not repair anything automatically. See [`ReconciliationService`](src/main/java/com/vishesh/foodcatalog/catalog/reconciliation/ReconciliationService.java) and [`ReconciliationServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/ReconciliationServiceTest.java).

## Run it locally

Requirements: Java 21, Maven, and Docker Desktop.

```powershell
cd global-food-catalog-platform
mvn test
```

For the complete local system, start the sibling integration repository:

```powershell
cd ..\deliveryhero-platform-integration
docker compose up -d --build
curl.exe -s http://localhost:8080/actuator/health/readiness
curl.exe -s http://localhost:8081/actuator/health/readiness
```

The [Dockerfile](Dockerfile) builds this service. Flyway migrations live in [`src/main/resources/db/migration`](src/main/resources/db/migration), and Hibernate is configured to validate the schema rather than create it.

## Evidence worth reading

| Question | Starting point |
|---|---|
| Does a change and outbox row roll back together? | [`OutletActivationRollbackIntegrationTest`](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletActivationRollbackIntegrationTest.java) |
| What happens after Kafka publication fails? | [`OutboxDeliveryServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/event/delivery/OutboxDeliveryServiceTest.java) |
| Can a dead-lettered Catalog event be replayed? | [`OutboxEventReplayServiceTest`](src/test/java/com/vishesh/foodcatalog/catalog/event/application/OutboxEventReplayServiceTest.java) |
| Does activation create one complete initialization event? | [`OutletActivationApiIntegrationTest`](src/test/java/com/vishesh/foodcatalog/catalog/api/OutletActivationApiIntegrationTest.java) |
| Are schema assumptions exercised against PostgreSQL? | [`CatalogSchemaIntegrationTest`](src/test/java/com/vishesh/foodcatalog/catalog/persistence/CatalogSchemaIntegrationTest.java) |
