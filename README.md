# FMZ Assemblers

**English** · [Polski](README.pl.md)

Turn a DTO into a command or query and map its result back to a DTO. The caller only needs `Dispatcher`. The same mapping library works on its own with Java 21 and `fmz-values`.

```java
var query = ExampleEntityQueryDTO.builder()
      .withActive(Input.of(true))
      .withColumns(Input.of(List.of(ExampleEntityColumn.LABEL)))
      .build();

var first = dispatcher.perform(query, ResultStrategy.cursor(20));
if (first.hasNext()) {
    var second = dispatcher.perform(query, ResultStrategy.cursor(20, first.getNextCursor()));
}
```

The [working example](https://github.com/filipmikolajzeglen/fmz-cqrs-example) returns the labels of active entities. The dispatcher discovers the input assembler. That assembler supplies the result assembler. The application never passes a third argument to `perform`.

## Choose a mapping

| Need | API |
| --- | --- |
| Construct a record or convert one value | `Assembler.of(...)` |
| Fill a DTO using setters and check field coverage | `StandardMapper.builder(...)` |
| Dispatch a public query and map results, including pages | `QueryAssembler` |
| Dispatch a public command that returns a DTO | `CommandAssembler` |
| Dispatch a command with no public result | `VoidCommandAssembler` |

## Installation

```xml
<dependency>
  <groupId>com.filipmikolajzeglen</groupId>
  <artifactId>fmz-assemblers</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
```

For CQRS operations add `com.filipmikolajzeglen.cqrs:fmz-cqrs-core:2.0.5-SNAPSHOT`. To build this repository locally, install `fmz-parent:2.0.4`, `fmz-values:1.0.0-SNAPSHOT`, core and persistence (`2.0.5-SNAPSHOT`). Run `mvn clean install` with Docker running for the PostgreSQL 16 tests. Persistence is a test dependency.

## 1. Convert a value

```java
Assembler<String, ExampleLabel> label = Assembler.of(ExampleLabel::new);
var normalized = label.assemble("  A  ");
Input<ExampleLabel> change = label.input(Input.of("  B  "));
```

`assemble` requires a non-null input and output. `input` and `choice` preserve omission, delegation and explicit null without calling the constructor. An already typed `Input<ExampleMinutes>` can pass through unchanged. Use `optional` for `Optional`, `list` to keep order and duplicates in an unmodifiable list, and `andThen` to chain conversions.

## 2. Define the result assembler

The class below comes from `fmz-cqrs-example`. The same mapper serves both commands and queries.

```java
@Component
final class ExampleEntityDTOAssembler extends StandardMapper<ExampleEntity, ExampleEntityDTO>
{
   ExampleEntityDTOAssembler()
   {
      super(builder(ExampleEntity.class, ExampleEntityDTO.class)
            .from(ExampleEntity::getId).sortableAs("id").nullSafe().convertWith(ExampleEntityId::new).to(ExampleEntityDTO::setId)
            .from(ExampleEntity::getLabel).sortableAs("label").nullSafe().convertWith(ExampleLabel::value).to(ExampleEntityDTO::setLabel)
            .from(ExampleEntity::getMinutes).sortableAs("minutes").to(ExampleEntityDTO::setMinutes)
            .from(ExampleEntity::getActive).sortableAs("active").to(ExampleEntityDTO::setActive)
            .from(ExampleEntity::getDescription).sortableAs("description").to(ExampleEntityDTO::setDescription)
            .ignore(ExampleEntity::getVersion));
   }
}
```

- `from` reads the entity. `to` writes the DTO. `nullSafe` skips conversion for missing columns and passes null to the setter.
- `sortableAs` declares a public order key. Ordering runs in the database on the original attribute. Hide technical fields with `ignore`.
- The builder checks source fields, including inherited ones, except static, synthetic and transient fields. A field can feed several destinations. Missing, unknown and conflicting declarations fail at construction. `selectedFields` narrows the check for a known projection. Never save a partial entity.
- For a local mapper, use `StandardMapper.builder(Source.class, Target.class)...build()`. It creates a new DTO with `assemble`, updates an existing DTO with `fill(target, source)` and accepts a factory such as `Target::new`. Keep shared converters stateless.

## 3. Connect the public query

```java
@Component
record ExampleEntityQueryAssembler(ExampleEntityDTOAssembler resultAssembler)
      implements QueryAssembler<ExampleEntityQueryDTO, ExampleEntity, ExampleEntityDTO>
{
   @Override
   public ExampleEntityQuery assemble(ExampleEntityQueryDTO dto)
   {
      return ExampleEntityQuery.builder()
            .withId(dto.getId())
            .withActive(dto.getActive())
            .withMinutes(dto.getMinutes())
            .withColumns(dto.getColumns().map(columns -> columns.stream()
                  .<Getter<ExampleEntity, ?>>map(column -> column.getter).toList()))
            .build();
   }
}
```

Register the two classes with Spring `@Component` or Micronaut `@Singleton`. A manual `DispatcherRegistry` takes the input assembler in its performers list. The record component implements `resultAssembler()`. Register one binding per public DTO. The autonomous `ExampleEntityQuery` has its own `perform` method.

1. The dispatcher validates the public DTO when a validator is configured.
2. `assemble` builds the internal query. `context.perform` passes it through the interceptors with translated ordering and a transformed result strategy.
3. The performer reads the data. A single item uses `assemble`, a collection uses `list`, and `count` and `exist` skip result mapping. Preserve order and row count in custom batch assemblers.
4. Both cursor tokens pass through unchanged. To go back use `ResultStrategy.cursor(20, second.getPreviousCursor())` when `second.hasPrevious()`. Only visible rows reach the result assembler. The token can contain unselected ordering values.

## 4. Connect the create command

```java
@Component
record ExampleEntityCreateCommandAssembler(ExampleEntityDTOAssembler resultAssembler)
      implements CommandAssembler<ExampleEntityCreateCommandDTO, ExampleEntity, ExampleEntityDTO>
{
   @Override
   public ExampleEntityCreateCommand assemble(ExampleEntityCreateCommandDTO dto)
   {
      return new ExampleEntityCreateCommand(new ExampleLabel(dto.getLabel()), dto.getMinutes(), dto.getActive());
   }
}
```

Call `dispatcher.execute(request)`. The input assembler is the executor of the public command. An exception while mapping the result propagates through the public transaction interceptor. For `Command<Void>` implement only `assemble` on `VoidCommandAssembler`. For requests outside the command hierarchy, `CommandAdapter` maps the result after the internal command returns. An explicit `AssemblingQueryPerformer` and a `QueryAssembler` are alternative registrations for a query.

**Transaction boundary.** With a managed dispatcher, a runtime failure in `CommandAssembler` result mapping can roll back the insert. A standalone `CommandAdapter` maps after the command transaction has committed unless a caller supplied an outer transaction. If mapping must succeed before commit, dispatch the public command DTO. See the [PostgreSQL example](https://github.com/filipmikolajzeglen/fmz-cqrs-example).

### Mapping rules for partial updates

`nullSafe()` can write null. To keep the current value when an input is absent, use `conditional(...)` and `endConditional()`. Steps run in order, so put `check(predicate)` before setters. For derived values, `fromSource()` and `fromUnhandled(reader)` do not claim field coverage. If a method reference is unavailable, supply the field name explicitly with `from("label", reader)`. For immutable records, test the mapping with `Coverage.verify` and assert the resulting values separately.

## Execution context

Bind metadata before dispatch. `CommandAssembler` and `QueryAssembler` share the scope with the internal operation and the result mapper. Inject `ExecutionContextProvider` and read `current()` at mapping time. Here `CORRELATION_ID` is a `ContextKey<UUID>` from FMZ Core.

```java
var execution = ExecutionContext.empty().with(CORRELATION_ID, requestId);
var saved = dispatcher.withContext(execution).execute(createDTO);
var rows = dispatcher.withContext(execution).perform(queryDTO, ResultStrategy.all());
var mapped = adapter.withContext(execution).execute(source);
```

`CommandAdapter.withContext` includes input and output mapping in the same scope, even though both happen outside the dispatcher's transaction. It returns a new adapter. Its original scope is restored if mapping throws. Metadata never permits a write from a query.

[AssemblerContextSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblerContextSpec.groovy)

## Where can an assembler run a command?

When FMZ dispatches a public query, both `QueryAssembler` input mapping and synchronous result mapping run inside that query. Calling `dispatcher.execute(...)` from either step raises `CommandInQueryException`, even with an injected dispatcher. Put writes in a command. If the command needs to read first, wait for `perform(...)` to return before dispatching the write.

## When to send a notification

Keep DTO mapping in the assembler. Schedule external work in the internal command or its executor with `context.afterCommit(() -> notifications.send(id))`. If the public `CommandAssembler` fails while mapping the result, the shared transaction rolls back and the notification is discarded. With a standalone `CommandAdapter` and no outer transaction, delivery may already have occurred before result mapping begins. A query assembler cannot schedule an after-commit action.

For durable delivery use [Transactional Outbox](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence#transactional-outbox) from `fmz-cqrs-persistence`. Enqueue with `context.execute(EnqueueMessageCommand.of(topic, payload))` inside the business command. Only the worker should send that message. A second send from `afterCommit` would duplicate delivery.

## More examples

- [MappingExample.java](src/test/java/com/filipmikolajzeglen/assemblers/MappingExample.java) — `fromNested`, `fromEnum`, `conditional`, `check`, `beginStream`, `collectToList`, `fromSource`, `fromUnhandled`.
- [Catalog.java](src/test/java/com/filipmikolajzeglen/assemblers/Catalog.java) — DTO, JPA, `QueryAssembler`, `CommandAssembler`.
- [AssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblerSpec.groovy) — `Coverage.verify`, `optional`, `andThen`.
- [AssemblingQueryPerformerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblingQueryPerformerSpec.groovy) — `orderingMapper`, `expandCursor`.
- [CommandAssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/CommandAssemblerSpec.groovy) — `execute`, `VoidCommandAssembler`.
- [ProjectionSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/ProjectionSpec.groovy) — PostgreSQL, SQL, rollback.

## Declaring a public operation

Place `@ApiOperation` on the server-side input assembler. The public DTO does not import the internal command. The optional `target` allows grants by internal operation name.

```java
@ApiOperation(value = "example-entity.create", groups = "example-entity.manage",
      target = ExampleEntityCreateCommand.class,
      rest = "POST /entities", grpc = "/example.v1.Entities/Create")
```

For a class without annotations, register the binding with the builder.

```java
var catalog = ApiCatalog.builder()
      .operation(ExampleEntityCreateCommandDTO.class, "example-entity.create",
            method -> method.target(ExampleEntityCreateCommand.class)
                  .groups("example-entity.manage")
                  .rest("POST /entities").grpc("/example.v1.Entities/Create"))
      .build();
```

The catalog rejects duplicate DTO types, IDs or routes. Use `ClientSettings.configure` to add explicit bindings. The annotation is metadata. [FMZ Security](https://github.com/filipmikolajzeglen/fmz-security) and its dispatcher policy enforce permissions.
