# FMZ Assemblers

Small, typed mappings for Java 21. `Assembler` and `Coverage` run on the JDK alone.
The optional `com.filipmikolajzeglen.assemblers.cqrs` package works with FMZ CQRS.

## Install locally

Use Maven with `com.filipmikolajzeglen:fmz-parent:2.0.4` available. Install `fmz-cqrs-core` and
`fmz-cqrs-persistence` at `2.0.5-SNAPSHOT` first. Run `mvn clean install` here with Docker running.
The integration tests start PostgreSQL 16 with Testcontainers. Persistence is test-scoped.

```xml
<dependency>
  <groupId>com.filipmikolajzeglen</groupId>
  <artifactId>fmz-assemblers</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
```

Applications using `CommandAdapter` or `Projection` also need
`com.filipmikolajzeglen.cqrs:fmz-cqrs-core:2.0.5-SNAPSHOT` on the classpath.

## Map values

```java
record Minutes(int value) {
    Minutes {
        if (value < 1 || value > 1440) throw new IllegalArgumentException("minutes");
    }
}
record Row(long id, String label, Minutes duration, String note) {}
record Summary(long id, String label) {}
record Detail(Summary service, int minutes) {}

Assembler<Row, Summary> summary = Assembler.of(row -> new Summary(row.id(), row.label()));
Assembler<Row, Detail> detail = Assembler.of(row ->
    new Detail(summary.assemble(row), row.duration().value()));
Assembler<Row, String> label = summary.andThen(Summary::label);

List<Summary> pageItems = summary.list(rows);
Optional<Detail> maybeDetail = detail.optional(maybeRow);
```

`Assembler.of` rejects null inputs and null outputs. Direct implementations of `assemble` must honor
the same contract. `list` preserves order and duplicates and returns an unmodifiable list.
Use `optional` for absence. A null result from an assembler is an error even for an optional source.

An assembler may depend on other assemblers. Use constructor injection or a factory bean in the application.
Give each view a distinct type or qualifier. Keep request data and I/O out of shared mappings.

## Adapt a command

```java
Assembler<Request, Add> input = Assembler.of(r ->
    new Add(r.code(), r.label(), new Minutes(r.minutes())));
Assembler<Item, Created> output = Assembler.of(item -> new Created(item.itemId));
var create = new CommandAdapter<>(dispatcher, input, output);
Created result = create.execute(request);
```

A `CommandAdapter` requires a non-null command result. For a `Command<Void>`, map the input and call
`dispatcher.execute(input.assemble(request))` directly. The dispatcher sees the internal operation.
Apply validation and authorization of the external contract at the application boundary.

## Project a query

```java
Projection<Row, Summary> projection = new Projection<>(dispatcher, query, summary);
Order order = switch (publicSortKey) {
    case "name" -> new Order("label", Order.Direction.ASC);
    case "newest" -> new Order("id", Order.Direction.DESC);
    default -> throw new IllegalArgumentException("Unknown sort key");
};
PagedResult<Summary> page = projection.paged(1, 20, order);
SliceResult<Summary> slice = projection.sliced(0, 20, order);
```

Each method dispatches one query with a fresh strategy. `single` requires one row and `optional`
allows zero or one. `first`, `all`, `paged` and `sliced` take zero or more trusted `Order` arguments.
Map external sort names explicitly. Apply ordering and a unique tie-breaker in the handler before pagination.
`paged` starts at page zero. `sliced` takes a row offset. Projection preserves the returned metadata and
maps only the selected content. `count` and `exists` skip the assembler entirely.

Mapping runs after the dispatcher returns. Fetch all required values up front. Lazy properties may be
unavailable at that point. A mapping failure after command dispatch cannot roll back an already committed
write. Use an outer application transaction if the mapping must succeed before commit.

## Check record coverage

```java
Coverage.verify(Row.class, Set.of("id", "label", "duration"),
    Map.of("note", "Visible only to staff"));
```

This test helper checks declared component names, missing fields, stale names, overlap and exclusion reasons.
It cannot prove which accessors the function calls. Test the actual DTO values too.

## Executable examples

- [Catalog.java](src/test/java/com/filipmikolajzeglen/assemblers/Catalog.java) wires typed commands,
  value objects, summary and detail views with both in-memory and JPA handlers.
- [ProjectionSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/ProjectionSpec.groovy) exercises
  all eight result strategies, SQL statement counts, ordering, rollback and optimistic locking.
- [AssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblerSpec.groovy) covers
  a second domain, null handling, composition and schema changes.
