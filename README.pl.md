# FMZ Assemblers

[English](README.md) · **Polski**

Assembler przekształca DTO w komendę lub zapytanie, a wynik w DTO odpowiedzi. Wywołującemu wystarcza `Dispatcher`. Samo mapowanie działa również w zwykłej Javie 21 z `fmz-values`.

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

[Działający przykład](https://github.com/filipmikolajzeglen/fmz-cqrs-example) zwraca etykiety aktywnych encji. Dispatcher odnajduje assembler wejściowy. Ten udostępnia assembler wyniku. Nie trzeba przekazywać trzeciego argumentu do `perform`.

## Jak wybrać mapowanie

| Potrzeba | API |
| --- | --- |
| Utworzenie rekordu lub przeliczenie jednej wartości | `Assembler.of(...)` |
| Wypełnienie DTO setterami z kontrolą pokrycia pól | `StandardMapper.builder(...)` |
| Wykonanie publicznego zapytania i mapowanie wyników, także stron | `QueryAssembler` |
| Wykonanie publicznej komendy zwracającej DTO | `CommandAssembler` |
| Komenda bez publicznego wyniku | `VoidCommandAssembler` |

## Instalacja

```xml
<dependency>
  <groupId>com.filipmikolajzeglen</groupId>
  <artifactId>fmz-assemblers</artifactId>
  <version>1.0.0-SNAPSHOT</version>
</dependency>
```

Do obsługi CQRS dodaj `com.filipmikolajzeglen.cqrs:fmz-cqrs-core:2.0.5-SNAPSHOT`. Aby zbudować repozytorium lokalnie, zainstaluj `fmz-parent:2.0.4`, `fmz-values:1.0.0-SNAPSHOT`, core i persistence (`2.0.5-SNAPSHOT`). Uruchom `mvn clean install` z działającym Dockerem do testów PostgreSQL 16. Persistence jest zależnością testową.

## 1. Konwersja wartości

```java
Assembler<String, ExampleLabel> label = Assembler.of(ExampleLabel::new);
var normalized = label.assemble("  A  ");
Input<ExampleLabel> change = label.input(Input.of("  B  "));
```

`assemble` wymaga niepustej referencji na wejściu i wyjściu. `input` i `choice` zachowują pominięcie, delegację i jawny `null` bez wywoływania konstruktora. Gotowe `Input<ExampleMinutes>` przekaż bez zmian. `optional` obsługuje `Optional`, `list` tworzy niemodyfikowalną listę z zachowaniem kolejności i powtórzeń, a `andThen` łączy konwersje.

## 2. Assembler wyniku

Poniższa klasa pochodzi z `fmz-cqrs-example`. Ten sam mapper obsługuje komendy i zapytania.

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

- `from` odczytuje pole encji, a `to` ustawia pole DTO. `nullSafe` pomija konwersję niepobranej wartości i przekazuje `null` do settera.
- `sortableAs` deklaruje publiczny klucz sortowania. Baza sortuje po oryginalnym atrybucie. `ignore` jawnie wyklucza pole techniczne.
- Builder sprawdza pola źródła, również dziedziczone, z wyjątkiem statycznych, syntetycznych i `transient`. Jedno pole może zasilać kilka miejsc. Brakujące, nieznane lub sprzeczne deklaracje zgłoszą błąd podczas tworzenia mappera. `selectedFields` ogranicza kontrolę do znanej projekcji. Częściowej encji nie zapisuj.
- Samodzielny mapper utwórz przez `StandardMapper.builder(Source.class, Target.class)...build()`. `assemble` tworzy DTO, a `fill(target, source)` uzupełnia istniejące. Możesz podać fabrykę `Target::new`. Współdzielone konwertery powinny być bezstanowe.

## 3. Powiązanie publicznego zapytania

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

Zarejestruj obie klasy jako `@Component` w Springu lub `@Singleton` w Micronaucie. Przy ręcznym tworzeniu `DispatcherRegistry` dodaj assembler wejścia do listy performerów. Komponent rekordu dostarcza metodę `resultAssembler()`. Każde publiczne DTO powinno mieć jedno powiązanie. Autonomiczne `ExampleEntityQuery` ma własną metodę `perform`.

1. Dispatcher sprawdza DTO, jeśli aplikacja udostępnia walidator.
2. `assemble` buduje zapytanie wewnętrzne. `context.perform` przekazuje je przez interceptory z przetłumaczonym sortowaniem i dopasowaną strategią wyniku.
3. Performer odczytuje dane. Pojedynczy element obsługuje `assemble`, kolekcję `list`, a `count` i `exist` pomijają mapowanie wyników. Własne mapowanie partii musi zachować kolejność i liczbę wierszy.
4. Oba kursory przechodzą bez zmian. Gdy `second.hasPrevious()`, wróć przez `ResultStrategy.cursor(20, second.getPreviousCursor())`. Assembler wyniku dostaje tylko widoczne wiersze. Token może zawierać wartości niewybranych pól sortowania.

## 4. Powiązanie komendy tworzenia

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

Wywołaj `dispatcher.execute(request)`. Assembler wejścia jest executorem publicznej komendy. Wyjątek z mapowania wyniku trafia do interceptora transakcji publicznej komendy. Dla `Command<Void>` wystarczy implementacja `assemble` w `VoidCommandAssembler`. Dla żądań spoza hierarchii komend `CommandAdapter` mapuje wynik po powrocie z komendy wewnętrznej. Dla zapytania wybierz jedno powiązanie, `AssemblingQueryPerformer` albo `QueryAssembler`.

**Granica transakcji.** Przy działającym interceptorze transakcji wyjątek wykonania podczas mapowania wyniku przez `CommandAssembler` może wycofać zapis. Samodzielny `CommandAdapter` mapuje po zatwierdzeniu transakcji komendy, o ile wywołujący nie otworzył transakcji zewnętrznej. Jeśli wynik ma powstać przed zatwierdzeniem zapisu, przekaż dispatcherowi publiczne DTO komendy. Zobacz [przykład PostgreSQL](https://github.com/filipmikolajzeglen/fmz-cqrs-example).

### Reguły dla częściowych aktualizacji

`nullSafe()` może zapisać null. Aby zachować dotychczasową wartość przy pominięciu argumentu, użyj `conditional(...)` i `endConditional()`. Kroki wykonują się kolejno, więc umieść `check(predicate)` przed setterami. Dla wartości wyliczanych `fromSource()` i `fromUnhandled(reader)` nie oznaczają pól jako obsłużonych. Jeśli nie możesz użyć referencji do metody, wskaż nazwę wprost przez `from("label", reader)`. Dla rekordów sprawdź pokrycie pól przez `Coverage.verify` i osobno zweryfikuj wartości wyniku.

## Kontekst wykonania

Ustaw metadane przed wywołaniem dispatchera. `CommandAssembler` i `QueryAssembler` współdzielą zakres z operacją wewnętrzną i assemblerem wyniku. Wstrzyknij `ExecutionContextProvider` i odczytuj `current()` w czasie mapowania. W przykładzie `CORRELATION_ID` ma typ `ContextKey<UUID>` z FMZ Core.

```java
var execution = ExecutionContext.empty().with(CORRELATION_ID, requestId);
var saved = dispatcher.withContext(execution).execute(createDTO);
var rows = dispatcher.withContext(execution).perform(queryDTO, ResultStrategy.all());
var mapped = adapter.withContext(execution).execute(source);
```

`CommandAdapter.withContext` obejmuje tym samym zakresem mapowanie wejścia i wyniku, choć oba pozostają poza transakcją dispatchera. Metoda zwraca nowy adapter. Po wyjątku mapowania wraca poprzedni zakres. Metadane nie pozwalają na zapis z zapytania.

[AssemblerContextSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblerContextSpec.groovy)

## Kiedy assembler może uruchomić komendę?

Gdy FMZ wykonuje publiczne zapytanie, zarówno mapowanie wejścia przez `QueryAssembler`, jak i synchroniczne mapowanie wyniku odbywają się w ramach tego zapytania. Wywołanie `dispatcher.execute(...)` w którymkolwiek z tych miejsc powoduje `CommandInQueryException`, również przy wstrzykniętym dispatcherze. Zapis umieść w komendzie. Jeśli komenda musi najpierw odczytać dane, zleć zapis po powrocie z `perform(...)`.

## Kiedy wysłać powiadomienie

Zostaw mapowanie DTO w assemblerze. W komendzie wewnętrznej lub jej executorze zaplanuj operację zewnętrzną przez `context.afterCommit(() -> notifications.send(id))`. Jeśli publiczny `CommandAssembler` zgłosi wyjątek przy mapowaniu wyniku, wspólna transakcja zostanie wycofana, a powiadomienie pominięte. Przy samodzielnym `CommandAdapter` bez zewnętrznej transakcji wysyłka mogła już nastąpić przed rozpoczęciem mapowania wyniku. Assembler zapytania nie może zaplanować akcji po zatwierdzeniu.

Jeśli wysyłka ma przetrwać restart, użyj [Transactional Outbox](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/README.pl.md#transactional-outbox) z `fmz-cqrs-persistence`. Zapisz wiadomość przez `context.execute(EnqueueMessageCommand.of(topic, payload))` wewnątrz komendy biznesowej. Wysyłkę pozostaw procesowi obsługującemu outbox. Dodatkowa wysyłka tej samej wiadomości w `afterCommit` spowodowałaby duplikat.

## Więcej przykładów

- [MappingExample.java](src/test/java/com/filipmikolajzeglen/assemblers/MappingExample.java) — `fromNested`, `fromEnum`, `conditional`, `check`, `beginStream`, `collectToList`, `fromSource`, `fromUnhandled`.
- [Catalog.java](src/test/java/com/filipmikolajzeglen/assemblers/Catalog.java) — DTO, JPA, `QueryAssembler`, `CommandAssembler`.
- [AssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblerSpec.groovy) — `Coverage.verify`, `optional`, `andThen`.
- [AssemblingQueryPerformerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/AssemblingQueryPerformerSpec.groovy) — `orderingMapper`, `expandCursor`.
- [CommandAssemblerSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/CommandAssemblerSpec.groovy) — `execute`, `VoidCommandAssembler`.
- [ProjectionSpec](src/test/groovy/com/filipmikolajzeglen/assemblers/ProjectionSpec.groovy) — PostgreSQL, SQL, rollback.

## Deklaracja publicznej metody

Umieść `@ApiOperation` na assemblerze wejściowym po stronie serwera. Publiczne DTO nie importuje klasy komendy. Nazwa `target` jest opcjonalnym powiązaniem do nadawania praw przez nazwę operacji wewnętrznej.

```java
@ApiOperation(value = "example-entity.create", groups = "example-entity.manage",
      target = ExampleEntityCreateCommand.class,
      rest = "POST /entities", grpc = "/example.v1.Entities/Create")
```

Alternatywą dla klasy bez adnotacji jest rejestracja przez builder.

```java
var catalog = ApiCatalog.builder()
      .operation(ExampleEntityCreateCommandDTO.class, "example-entity.create",
            method -> method.target(ExampleEntityCreateCommand.class)
                  .groups("example-entity.manage")
                  .rest("POST /entities").grpc("/example.v1.Entities/Create"))
      .build();
```

Katalog odrzuca podwójną rejestrację typu DTO, identyfikatora lub trasy. Własne powiązania można dodać w `ClientSettings.configure`. Adnotacja sama w sobie nie egzekwuje uprawnień. Za egzekwowanie odpowiada [FMZ Security](https://github.com/filipmikolajzeglen/fmz-security) i jego polityka w dispatcherze.
