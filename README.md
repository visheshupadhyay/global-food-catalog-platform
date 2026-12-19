# One Shared Catalog. Many Outlet Decisions. No Silent Overwrites.

> An independent Catalog Command Service inspired by Delivery Hero's published
> restaurant-chain catalog challenge. It is a bounded engineering MVP, not a
> representation of Delivery Hero's production system.

A restaurant chain does not really have one menu. It has one starting point
and many legitimate exceptions.

| Product | Brand catalog | Downtown | Airport |
| --- | ---: | ---: | ---: |
| Classic Burger | EUR 10 | EUR 10 | EUR 11 local price |
| Coke | EUR 3 | Available | Unavailable locally |

When headquarters changes the Burger to EUR 12, Downtown should inherit EUR
12. Airport should keep EUR 11. Neither outlet should accidentally change the
other. At the same time, an administrator may be editing an old version of the
item, or Kafka may be unavailable just after the catalog update is accepted.

This service owns the authoritative catalog state and makes those changes safe
to accept. It does **not** build customer responses and it does **not** read
the Effective Menu Service database. Its downstream partner,
[Effective Menu Service](https://github.com/visheshupadhyay/effective-menu-service),
owns the customer-facing projection.

## Quick Overview

- **Owns:** restaurant chains, menu groups, outlets, shared and local items,
  sparse outlet overrides, schedules, seasonal availability, modifiers, and
  bundle composition.
- **Protects:** ownership, lifecycle, version, graph, and transaction
  invariants before a catalog mutation is committed.
- **Publishes:** a durable, versioned outbox record in the same PostgreSQL
  transaction as the catalog mutation.
- **Does not promise:** synchronous customer-menu updates or exactly-once
  Kafka delivery. Propagation is asynchronous and consumers must tolerate
  duplicates.

Built with Java 21, Spring Boot, PostgreSQL/Flyway, Kafka, and Testcontainers.

## The Catalog write path

The important boundary is the PostgreSQL transaction. Kafka publication starts
only after Catalog state and delivery intent are durable.

~~~mermaid
flowchart LR
    Admin[Administrator] --> Api[Catalog REST API]
    Api --> Rules[Validation and domain rules]
    Rules --> Command[Command service]

    subgraph Postgres[Catalog PostgreSQL: one transaction]
        Command --> State[(Catalog state)]
        Command --> Outbox[(Outbox event: PENDING)]
    end

    Outbox --> Worker[Scheduled outbox worker]
    Worker --> Kafka[Kafka]
    Kafka --> Downstream[Effective Menu Service]
~~~

The outbox worker is intentionally outside the original transaction. A
successful Catalog request means **the change and the intent to publish it are
stored**, not that every customer snapshot has already caught up.

## The engineering decisions behind the service

### 1. Share the menu, not hundreds of copied rows

**The problem.** Copying a chain menu into every outlet makes a later base
change a mass-update problem. It also makes it easy for an outlet-specific
price to leak into another outlet.

**The decision.** A shared item belongs to a MenuGroup; an outlet-local item
belongs directly to an Outlet. An OutletOverride stores only the fields an
outlet changes: price, availability, or visibility. A missing field means
"inherit the current base value."

When a shared item changes, MenuItemService finds its assigned outlets and
builds an event with the value resolved for each outlet. A local override is
therefore preserved while the fields it did not override continue to inherit.
The resolver also prevents an outlet from making a base-hidden item visible.

**Why this approach.** It keeps one authoritative base item while allowing
local exceptions. The cost is explicit resolution and careful validation rather
than a trivial copied-menu query.

Relevant implementation and tests: [DefaultEffectiveMenuResolver](src/main/java/com/vishesh/foodcatalog/catalog/effective/application/DefaultEffectiveMenuResolver.java),
[OutletOverrideService](src/main/java/com/vishesh/foodcatalog/catalog/application/OutletOverrideService.java),
[MenuItemService](src/main/java/com/vishesh/foodcatalog/catalog/application/MenuItemService.java),
[DefaultEffectiveMenuResolverTest](src/test/java/com/vishesh/foodcatalog/catalog/effective/application/DefaultEffectiveMenuResolverTest.java),
[OutletOverrideServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletOverrideServiceTest.java),
and [CatalogSchemaIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/persistence/CatalogSchemaIntegrationTest.java).

### 2. Detect conflicting edits instead of guessing how to merge them

**The problem.** Two administrators can both open Burger version 7. One changes
its price; the other later submits an availability change based on the old
screen. Silently accepting both can overwrite a newer decision.

**The decision.** Mutating requests carry an expectedVersion. Application
services reject a stale version before writing. MenuItemEntity and OutletEntity
also use JPA @Version, so persistence can detect a concurrent database update
beyond the request-level comparison.

**What happens.** The first accepted update advances the aggregate version. A
later request based on the old version is rejected; the client must reload and
make an intentional retry. There is no automatic field merge.

**Why this approach.** Optimistic concurrency avoids holding database locks
while a person edits a menu. It shifts conflict resolution to the caller,
which is appropriate when the service cannot safely infer business intent.

Relevant implementation and tests: [MenuItemService](src/main/java/com/vishesh/foodcatalog/catalog/application/MenuItemService.java),
[MenuItemEntity](src/main/java/com/vishesh/foodcatalog/catalog/persistence/entity/MenuItemEntity.java),
[MenuItemServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/MenuItemServiceTest.java),
and [OutletActivationApiIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/api/OutletActivationApiIntegrationTest.java).

### 3. Persist the change and its publication intent together

**The problem.** Calling Kafka after a database update leaves a failure window:
PostgreSQL can commit a new price and the process can fail before Kafka hears
about it. The Catalog and customer-facing menu would then diverge with no
durable evidence of what was missed.

**The decision.** Transactional command services save Catalog state and a JSON
outbox event through [CatalogEventOutboxWriter](src/main/java/com/vishesh/foodcatalog/catalog/event/application/CatalogEventOutboxWriter.java)
in the same transaction. If event serialization or outbox persistence fails,
the command fails and the transaction rolls back.

After commit, [OutboxDeliveryWorker](src/main/java/com/vishesh/foodcatalog/catalog/event/delivery/OutboxDeliveryWorker.java)
claims due PENDING work. [KafkaOutboxEventPublisher](src/main/java/com/vishesh/foodcatalog/catalog/event/delivery/KafkaOutboxEventPublisher.java)
waits for the broker acknowledgement before the event is marked PUBLISHED. A
temporary failure returns it to PENDING with an increasing retry delay. At the
configured retry limit it moves to DLQ. Stale PROCESSING claims are recovered
after their timeout.

**What happens when recovery needs help.**
[OutboxEventReplayService](src/main/java/com/vishesh/foodcatalog/catalog/event/application/OutboxEventReplayService.java)
creates a fresh PENDING event with a new event ID and retains the original event
ID as history. It does not rewrite the failed record.

This gives durable delivery intent and at-least-once
publication, not end-to-end exactly-once delivery. A crash after Kafka accepts
a payload but before Catalog records PUBLISHED can produce a later duplicate.
The downstream service is responsible for idempotent consumption.

Relevant implementation and tests: [OutboxDeliveryServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/event/delivery/OutboxDeliveryServiceTest.java)
covers publish success, retry backoff, recovery, and final DLQ transition.
[CatalogSchemaIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/persistence/CatalogSchemaIntegrationTest.java)
covers rollback when outbox persistence fails. [OutboxEventReplayServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/event/application/OutboxEventReplayServiceTest.java)
covers replay lineage and reset delivery state.

### 4. Activate an outlet with a complete first menu, not a partial guess

**The problem.** A sparse price-change event cannot safely create the first
customer menu for a new outlet. The read side needs a complete, resolved
starting point.

**The decision.** Outlets begin as DRAFT. On activation, OutletService:

1. verifies the outlet version and its active menu-group assignment;
2. asks [OutletMenuInitializationAssembler](src/main/java/com/vishesh/foodcatalog/catalog/application/OutletMenuInitializationAssembler.java)
   to assemble the complete resolved menu;
3. changes the outlet to ACTIVE; and
4. writes one OUTLET_MENU_INITIALIZED outbox event in the same transaction.

The initialization body includes resolved item values as well as the configured
schedules, seasonal availability, modifiers, and bundle structure required by
the downstream read model. A repeat activation of an already active outlet is
safe: it returns the outlet without creating another initialization event.

The first event is larger than an incremental update. In return,
the read side starts with a coherent snapshot instead of inferring an unknown
history from later changes.

Relevant implementation and tests: [OutletService](src/main/java/com/vishesh/foodcatalog/catalog/application/OutletService.java),
[OutletServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletServiceTest.java),
[OutletActivationApiIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/api/OutletActivationApiIntegrationTest.java),
and [OutletActivationRollbackIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletActivationRollbackIntegrationTest.java).

### 5. Put guardrails around complex menu composition

**The problem.** Bundles make a menu a graph rather than a flat list. Without
constraints, an administrator could create a cycle, an unbounded tree, or a
shared meal that points to an outlet-private child.

**The decision.** BundleCompositionService replaces a bundle's complete
direct-child list atomically. Before persistence it verifies that the request
has at least one and at most **25 direct children**, has no duplicate child or
display-order entries, and respects shared/outlet ownership. A shared bundle
cannot contain an outlet-local child; an outlet-local bundle can contain shared
children or children from the same outlet.

[BundleGraphValidator](src/main/java/com/vishesh/foodcatalog/catalog/application/BundleGraphValidator.java)
rejects cycles, more than **3 bundle-child hops**, and more than **250 resolved
components**. When a nested bundle changes, affected ancestor bundle snapshots
also receive newer events, so their downstream representation can be refreshed.

**Why these limits.** They make graph traversal and validation predictable.
The trade-off is deliberate: this MVP does not offer unlimited nesting or
arbitrarily large combinations.

Relevant implementation and tests: [BundleCompositionServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleCompositionServiceTest.java),
[BundleGraphValidatorTest](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleGraphValidatorTest.java),
[BundleSnapshotAssemblerTest](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleSnapshotAssemblerTest.java),
and [BundleCompositionOutboxIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleCompositionOutboxIntegrationTest.java).

### 6. Diagnose drift without pretending it can repair itself

**The problem.** A distributed read model can be missing, behind, or visibly
different from its Catalog source. Operators need a focused way to describe
that gap.

**The decision.** The reconciliation endpoint compares a Catalog item state to
the corresponding Effective Menu state and returns MATCH, MISSING_SNAPSHOT,
STALE_SNAPSHOT, or FIELD_MISMATCH. It compares the item/outlet identity,
version, price, availability, and visibility.

**Limitation.** This is deliberately a diagnostic, not a repair process or a
complete oracle for resolved overrides, schedules, seasons, modifiers, and
bundle correctness.

Relevant implementation and tests: [ReconciliationService](src/main/java/com/vishesh/foodcatalog/catalog/reconciliation/ReconciliationService.java),
[ReconciliationEndpointMvcTest](src/test/java/com/vishesh/foodcatalog/catalog/reconciliation/ReconciliationEndpointMvcTest.java),
and [ReconciliationServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/ReconciliationServiceTest.java).

## More than item fields: the catalog model

The command side also validates configuration that changes a customer's menu
later, without taking ownership of customer-time evaluation:

| Catalog concern | What this service validates and publishes |
| --- | --- |
| Weekly availability | Valid schedule windows, ownership, version checks, and base versus outlet-specific configuration. |
| Seasonal availability | Date-range validity, ownership, expected version, and the event needed to refresh a downstream snapshot. |
| Modifiers | Complete group/option replacement with ownership checks and atomic option price deltas. |
| Item lifecycle | DRAFT, ACTIVE, HIDDEN, and terminal ARCHIVED transitions. |
| Outlet overrides | A shared item only; at least one explicit overridden field; an archived item cannot be overridden. |

The Effective Menu Service evaluates current local time, seasonal dates, and
customer visibility from the state it receives. Keeping that serving concern
out of the write service is an intentional service boundary.

## Trade-offs made explicit

| Decision | Reasonable alternative | Trade-off accepted here |
| --- | --- | --- |
| Sparse overrides | Copy a full menu per outlet | More resolver logic, far less duplicated state and safer inheritance. |
| Transactional outbox | Write to PostgreSQL, then publish directly to Kafka | Extra delivery infrastructure, but no committed mutation without durable publication intent. |
| Optimistic version checks | Pessimistic database locks | Clients sometimes refresh and retry; editors do not hold locks while deciding. |
| Full initialization event | Infer a new outlet from incremental events | Larger first event, but a coherent first read-model snapshot. |
| Bounded bundle graph | Unlimited recursive composition | Less expressive nesting, predictable validation and traversal cost. |

These are retrospective engineering trade-offs, not claims that there is only
one valid design for a production catalog.

## Evidence you can audit

| Question | Evidence |
| --- | --- |
| Does a Catalog mutation roll back if its outbox row cannot be saved? | [CatalogSchemaIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/persistence/CatalogSchemaIntegrationTest.java) and [OutletActivationRollbackIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletActivationRollbackIntegrationTest.java) |
| Can an old item or outlet command overwrite newer state? | [MenuItemServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/MenuItemServiceTest.java), [OutletServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/OutletServiceTest.java), and [OutletActivationApiIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/api/OutletActivationApiIntegrationTest.java) |
| What happens after repeated Kafka publication failures? | [OutboxDeliveryServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/event/delivery/OutboxDeliveryServiceTest.java) |
| Can a dead-lettered event be replayed without losing history? | [OutboxEventReplayServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/event/application/OutboxEventReplayServiceTest.java) |
| Can an invalid bundle graph reach PostgreSQL? | [BundleGraphValidatorTest](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleGraphValidatorTest.java) and [BundleCompositionServiceTest](src/test/java/com/vishesh/foodcatalog/catalog/application/BundleCompositionServiceTest.java) |
| Are schema invariants exercised against PostgreSQL and Flyway? | [CatalogSchemaIntegrationTest](src/test/java/com/vishesh/foodcatalog/catalog/persistence/CatalogSchemaIntegrationTest.java) |

Useful deeper notes remain in [docs/outbox-flow.md](docs/outbox-flow.md),
[docs/domain-rules.md](docs/domain-rules.md), and
[docs/effective-menu-flow.md](docs/effective-menu-flow.md).

## Run and explore

Requirements: Java 21, Maven, and Docker Desktop for the full local platform.

~~~powershell
cd global-food-catalog-platform
mvn test
~~~

For the complete two-service environment, use the
[Platform Integration repository](https://github.com/visheshupadhyay/deliveryhero-platform-integration):

~~~powershell
cd ..\deliveryhero-platform-integration
docker compose up -d --build

# Shared-menu inheritance, sparse overrides, and asynchronous propagation.
.\scripts\demo-happy-path.ps1 -Auto

# Kafka outage, durable outbox recovery, duplicate delivery, and stale-event handling.
.\scripts\demo-failure-scenarios.ps1 -Auto

# Invalid bundle graphs and bounded nested-menu behavior.
.\scripts\demo-composed-menu-non-happy-path.ps1 -Auto
~~~

The integration repository owns the full-system explanation and executable
demonstrations. This README stays focused on the Catalog write-side decisions
that make those demonstrations meaningful.
