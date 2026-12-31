# FMZ Assemblers

Small, typed mappings for Java 21. The only required runtime library is `fmz-values`.
The optional `com.filipmikolajzeglen.assemblers.cqrs` package works with FMZ CQRS.

## Install locally

Use Maven with `com.filipmikolajzeglen:fmz-parent:2.0.4` available. Install `fmz-values:1.0.0-SNAPSHOT`, then `fmz-cqrs-core` and
`fmz-cqrs-persistence` at `2.0.5-SNAPSHOT` first. Run `mvn clean install` here with Docker running.
The integration tests start PostgreSQL 16 with Testcontainers. Persistence is test-scoped.

```xml
<dependency>
  <groupId>com.filipmikolajzeglen</groupId>
  <artifactId>fmz-assemblers</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
```

Applications using the `cqrs` package also need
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

## Preserve the intent of a DTO field

```java
Assembler<String, String> trim = Assembler.of(String::strip);
var mapper = StandardMapper.builder(Options.class, Target::new)
    .from(Options::label).convertWith(trim::input).to(Target::setLabel)
    .from(Options::caption).convertWith(trim::choice).to(Target::setCaption)
    .build();
```

`Assembler.input` and `Assembler.choice` preserve omitted inputs, delegated choices and explicit nulls without invoking the assembler. For a concrete input, the assembler must return a non-null result. Raw `Input.map` and `Choice.map` also invoke their function for explicit nulls. Use `optional` for a Java `Optional` result. The [compiled example](src/test/java/com/filipmikolajzeglen/assemblers/MappingExample.java) exercises both method references.

## Domain values at the DTO boundary

Pass an already typed value such as `Input<ExampleMinutes>` straight through the command assembler. Convert only properties that have a different type in the DTO.

```java
Assembler<String, ExampleLabel> label = Assembler.of(ExampleLabel::new);
Input<ExampleLabel> change = label.input(dto.getLabel());
```

`input` preserves omission and explicit null. The constructor runs only for concrete values. Use `Input<@NotBlank String>` on the DTO if a supplied label is required. With FMZ validation enabled, the dispatcher checks the DTO before assembly and checks the internal operation when it is dispatched.

For an output projection, use `.from(ExampleEntity::getLabel).nullSafe().convertWith(ExampleLabel::value).to(ExampleEntityDTO::setLabel)`. This avoids invoking the converter when the query omitted the column.

## Define a fluent mapper

For a mutable target with setters, declare the source fields once. The result is an `Assembler`
that also implements `Mapper.fill(target, source)` and `fillOrAssemble(target, source)`.

```java
record Request(String label, Integer minutes, List<String> tags, String internalNote) {}

Assembler<String, String> trim = Assembler.of(String::strip);
Mapper<Request, ServiceDto> mapper = StandardMapper.builder(Request.class, ServiceDto.class)
    .from(Request::label).assembleWith(trim).to(ServiceDto::setTitle)
    .from(Request::minutes).nullSafe().convertWith(Minutes::new).to(ServiceDto::setDuration)
    .from(Request::tags).beginStream(List::stream)
        .assembleElementsWith(trim).collectToList().to(ServiceDto::setTags)
    .ignore(Request::internalNote)
    .build();

ServiceDto created = mapper.assemble(request);
mapper.fill(existingDto, request);
```

- `build()` checks declared instance fields, including inherited fields. Static, transient and synthetic
  fields are excluded. A new field, a misspelled field or a field both mapped and ignored fails validation.
  The same source field can feed several destinations. Conditions count toward declared coverage.
- Use direct getter references, including `isActive` and record accessors. The builder reads method reference
  metadata at configuration time. For a lambda, a nonstandard property or a closed Java module, use
  `from("label", r -> r.label().strip())` and `ignore("internalNote")`.
- `fromUnhandled(reader)` and `fromSource()` supply derived values without claiming field coverage.
  `fromNested(Request::owner).next(Owner::name).endNested()` handles a missing intermediate object as null.
  `fromEnum(Source::status).convertTo(TargetStatus.class)` matches constants by name.
- `nullSafe()` propagates null through subsequent conversions to the setter. For patch operations where null
  should leave the old value untouched, use `conditional(r -> r.minutes() != null)` and `endConditional()`.
  `check(predicate)` throws if its condition fails. Steps run in order, so put checks before mutations.
- `collectToList()` returns an unmodifiable list. `convertElementsWith(function)` and `collect(collector)`
  support arbitrary transformations and collectors.
- Supply a no-argument target constructor or use `StandardMapper.builder(Request.class, ServiceDto::new)`
  with a factory returning a fresh instance. For immutable targets use `Assembler.of` with a constructor.
  Keep shared converters stateless. A built mapper snapshots its steps.

See [MappingExample.java](src/test/java/com/filipmikolajzeglen/assemblers/MappingExample.java) for
compiled mappings, conditional updates and optional JPA columns. The internal query loads the full
entity by default. The input assembler supplies the two getters needed by the public view.

## Call an autonomous query directly or through a DTO

Internal callers can use `dispatcher.perform(MyEntityQuery.of(true), ResultStrategy.all())`.
The autonomous query holds its filters and calls `context.perform(databaseQuery, strategy)`.
It needs no separate performer. A separate public request declares the DTO the client receives.

```java
public record MyEntityDTO(String label, int minutes) {}

public final class MyEntityQueryDTO extends Query<MyEntityDTO> {
    private final boolean active;

    public MyEntityQueryDTO(boolean active) {
        this.active = active;
    }

    public boolean isActive() {
        return active;
    }
}
```

Register the following two components. Spring uses `@Component`. In Micronaut use `@Singleton`.
The record component supplies `resultAssembler()`. The input assembler is also the public query
performer, so no additional bean, XML or dispatcher injection is required.

```java
@Component
record MyEntityQueryAssembler(MyEntityDTOAssembler resultAssembler)
        implements QueryAssembler<MyEntityQueryDTO, MyEntity, MyEntityDTO> {
    @Override
    public MyEntityQuery assemble(MyEntityQueryDTO dto) {
        return MyEntityQuery.of(dto.isActive());
    }
}

@Component
final class MyEntityDTOAssembler implements Assembler<MyEntity, MyEntityDTO> {
    @Override
    public MyEntityDTO assemble(MyEntity entity) {
        return new MyEntityDTO(entity.getLabel(), entity.getMinutes());
    }
}
```

```java
List<MyEntityDTO> results = dispatcher.perform(new MyEntityQueryDTO(true), ResultStrategy.all());
```

The public and internal calls both traverse the current interceptors. The result strategy keeps its
cardinality and paging metadata. Single results use `assemble`, batches use `list`, and `count` and
`exist` skip result mapping. For a manual registry add the input assembler to the query performers.
Register a single binding per public DTO. The autonomous query stays outside the list of performers.

Use a concrete result assembler or inject a factory-produced `Assembler<MyEntity, MyEntityDTO>`.
For mutable DTOs a factory can return `StandardMapper.builder(...).build()`. With a partial entity,
`selectedFields` restricts source coverage to selected fields. Never save a partial entity.
Plain assemblers preserve sort keys. A custom `orderingMapper()` can translate or restrict them.
`StandardMapper` accepts keys declared with `sortableAs`. Sorting uses the source value before conversion.

## Execute a command DTO

Use `CommandAssembler` for a public command that returns a mapped value. The following example assumes
`CreateMyEntityCommandDTO extends Command<MyEntityDTO>` and an internal command returning `MyEntity`.

```java
@Component
record CreateMyEntityCommandAssembler(MyEntityDTOAssembler resultAssembler)
        implements CommandAssembler<CreateMyEntityCommandDTO, MyEntity, MyEntityDTO> {
    @Override
    public CreateMyEntityCommand assemble(CreateMyEntityCommandDTO dto) {
        return CreateMyEntityCommand.of(dto.getLabel(), dto.getMinutes());
    }
}
```

```java
MyEntityDTO created = dispatcher.execute(request);
```

The result is assembled inside the public command invocation. A failure propagates through the enclosing
transaction interceptor. For a public `Command<Void>`, implement `VoidCommandAssembler<SaveCommandDTO>`
with just the `assemble` method. It executes the internal command once and discards any result.

### Existing integrations

`AssemblingQueryPerformer` supports existing explicit registrations. Use either an explicit performer
or a `QueryAssembler` for a given public query. `CommandAdapter` remains available for requests
outside the CQRS command hierarchy. Its result mapping runs after the internal command returns.
Use `dispatcher.perform(query, strategy)` for every public query, including paged, sliced and cursor results.

With `ResultStrategy.cursor(20)`, the query assembler translates public order names exactly as for `paged`. The data source builds the continuation from the original sort keys before mapping the visible rows. Pass the returned token unchanged to `ResultStrategy.cursor(20, page.getNextCursor())` only when `page.hasNext()` is true. Preserve row count and order in batch assemblers. The DTO can omit all ordering fields. The token itself may still contain their values.

## Check record coverage

```java
Coverage.verify(Row.class, Set.of("id", "label", "duration"),
    Map.of("note", "Visible only to staff"));
```

This test helper checks declared component names, missing fields, stale names, overlap and exclusion reasons.
It cannot prove which accessors the function calls. Test the actual DTO values too.

## Executable examples

- [CommandAssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/CommandAssemblerSpec.groovy)
  covers nested command execution, void responses and mapping failures.

- [AssemblingQueryPerformerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblingQueryPerformerSpec.groovy)
  covers both dispatcher calls, sorting, batch conversion and scalar strategies.

- [Catalog.java](src/test/java/com/filipmikolajzeglen/assemblers/Catalog.java) wires typed commands,
  value objects, summary and detail views with both in-memory and JPA implementations.
- [ProjectionSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/ProjectionSpec.groovy) exercises
  all eight result strategies, SQL statement counts, ordering, rollback and optimistic locking.
- [AssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblerSpec.groovy) covers
  a second domain, null handling, composition and schema changes.
