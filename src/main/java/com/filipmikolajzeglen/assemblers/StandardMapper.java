package com.filipmikolajzeglen.assemblers;

import java.io.Serializable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collector;
import java.util.stream.Stream;

/**
 * An ordered, immutable plan for mapping a source into a mutable target.
 * The builder checks source fields at build time. Converters run once per mapped value.
 */
public class StandardMapper<S, T> implements Mapper<S, T>
{
   private final Supplier<? extends T> factory;
   private final List<BiConsumer<T, S>> mappings;
   private final OrderingMapper orderingMapper;

   /** Compile the same immutable plan for a named result assembler or a standalone mapper. */
   protected StandardMapper(Builder<S, T> builder)
   {
      if (!builder.conditions.isEmpty())
      {
         throw new IllegalStateException("Missing endConditional()");
      }
      builder.source.verify(builder.selected, builder.used, builder.ignored);
      this.factory = builder.factory;
      this.mappings = List.copyOf(builder.mappings);
      this.orderingMapper = builder.orderingMapper;
   }

   @Override
   public OrderingMapper orderingMapper()
   {
      return orderingMapper;
   }

   public static <S, T> Builder<S, T> builder(Class<S> source, Class<T> target)
   {
      try
      {
         var constructor = target.getDeclaredConstructor();
         if (!constructor.trySetAccessible())
         {
            throw new IllegalArgumentException("Inaccessible constructor for " + target.getName());
         }
         return builder(source, () -> {
            try
            {
               return constructor.newInstance();
            }
            catch (ReflectiveOperationException ex)
            {
               throw new IllegalStateException("Cannot instantiate " + target.getName(), ex);
            }
         });
      }
      catch (NoSuchMethodException ex)
      {
         throw new IllegalArgumentException("Provide a target factory for " + target.getName(), ex);
      }
   }

   public static <S, T> Builder<S, T> builder(Class<S> source, Supplier<? extends T> factory)
   {
      return new Builder<>(source, factory);
   }

   @Override
   public T assemble(S source)
   {
      Objects.requireNonNull(source, "source");
      T target = Objects.requireNonNull(factory.get(), "factory result");
      fill(target, source);
      return target;
   }

   @Override
   public void fill(T target, S source)
   {
      Objects.requireNonNull(target, "target");
      Objects.requireNonNull(source, "source");
      mappings.forEach(mapping -> mapping.accept(target, source));
   }

   /** Serializable method references expose the name of the getter for coverage validation. */
   @FunctionalInterface
   public interface Getter<S, V> extends Function<S, V>, Serializable {}

   public static final class Builder<S, T>
   {
      private final MappingSource source;
      private final Supplier<? extends T> factory;
      private final List<BiConsumer<T, S>> mappings = new ArrayList<>();
      private final Deque<Conditional<S, T>> conditions = new ArrayDeque<>();
      private Set<String> selected = Set.of();
      private OrderingMapper orderingMapper = OrderingMapper.empty().asStrict();
      private final Set<String> used = new HashSet<>();
      private final Set<String> ignored = new HashSet<>();

      private Builder(Class<S> source, Supplier<? extends T> factory)
      {
         this.source = new MappingSource(Objects.requireNonNull(source, "source"));
         this.factory = Objects.requireNonNull(factory, "factory");
      }

      /** Restrict coverage to a query's selected source fields. An empty selection means the entire source. */
      public Builder<S, T> selectedFields(Collection<String> fields)
      {
         selected = Set.copyOf(fields);
         return this;
      }

      public <V> Property<S, T, V> from(Getter<S, V> getter)
      {
         return from(source.property(getter), getter);
      }

      public <V> Nested<S, T, V> fromNested(Getter<S, V> getter)
      {
         return new Nested<>(from(getter));
      }

      public <E extends Enum<E>> EnumProperty<S, T, E> fromEnum(Getter<S, E> getter)
      {
         return new EnumProperty<>(from(getter));
      }

      /** Explicit name for custom readers and modules with restricted reflection. */
      public <V> Property<S, T, V> from(String field, Function<S, V> reader)
      {
         return new Property<>(this, Objects.requireNonNull(field, "field"), reader, false);
      }

      /** Computed values do not count toward source field coverage. */
      public <V> Property<S, T, V> fromUnhandled(Function<S, V> reader)
      {
         return new Property<>(this, null, reader, false);
      }

      public Property<S, T, S> fromSource()
      {
         return fromUnhandled(Function.identity());
      }

      public Builder<S, T> ignore(Getter<S, ?> getter)
      {
         return ignore(source.property(getter));
      }

      public Builder<S, T> ignore(String field)
      {
         ignored.add(Objects.requireNonNull(field, "field"));
         return this;
      }

      /** Run the enclosed steps only when the predicate holds, including during fill. */
      public Builder<S, T> conditional(Predicate<? super S> predicate)
      {
         conditions.push(new Conditional<>(Objects.requireNonNull(predicate, "predicate"), new ArrayList<>()));
         return this;
      }

      public Builder<S, T> endConditional()
      {
         if (conditions.isEmpty())
         {
            throw new IllegalStateException("No conditional block to close");
         }
         var block = conditions.pop();
         var predicate = block.predicate();
         var steps = List.copyOf(block.steps());
         return custom((target, source) -> {
            if (predicate.test(source))
            {
               steps.forEach(step -> step.accept(target, source));
            }
         });
      }

      public Builder<S, T> check(Predicate<? super S> predicate)
      {
         Objects.requireNonNull(predicate, "predicate");
         return custom((target, source) -> {
            if (!predicate.test(source))
            {
               throw new IllegalStateException("Mapping check failed for " + source.getClass().getName());
            }
         });
      }

      private record Conditional<S, T>(Predicate<? super S> predicate, List<BiConsumer<T, S>> steps) {}

      /** Append an explicit target-first operation. Its source fields still require a declaration. */
      public Builder<S, T> custom(BiConsumer<T, S> mapping)
      {
         var steps = conditions.isEmpty() ? mappings : conditions.peek().steps();
         steps.add(Objects.requireNonNull(mapping, "mapping"));
         return this;
      }

      public Builder<S, T> configureWith(Consumer<Builder<S, T>> configuration)
      {
         configuration.accept(this);
         return this;
      }

      public StandardMapper<S, T> build()
      {
         return new StandardMapper<>(this);
      }
   }

   public static final class Property<S, T, V>
   {
      private final Builder<S, T> builder;
      private final String field;
      private final Function<S, V> reader;
      private final boolean nullSafe;
      private final String orderingKey;

      private Property(Builder<S, T> builder, String field, Function<S, V> reader, boolean nullSafe)
      {
         this(builder, field, reader, nullSafe, null);
      }

      private Property(Builder<S, T> builder, String field, Function<S, V> reader, boolean nullSafe, String orderingKey)
      {
         this.orderingKey = orderingKey;
         this.builder = builder;
         this.field = field;
         this.reader = Objects.requireNonNull(reader, "reader");
         this.nullSafe = nullSafe;
      }

      /** Propagate null to the setter, skipping subsequent conversions for missing values. */
      public Property<S, T, V> nullSafe()
      {
         return new Property<>(builder, field, reader, true, orderingKey);
      }

      public <U> Property<S, T, U> convertWith(Function<? super V, ? extends U> converter)
      {
         Objects.requireNonNull(converter, "converter");
         return new Property<>(builder, field, source -> {
            V value = reader.apply(source);
            return nullSafe && value == null ? null : converter.apply(value);
         }, nullSafe, orderingKey);
      }

      public <U> Property<S, T, U> assembleWith(Assembler<? super V, ? extends U> assembler)
      {
         return convertWith(assembler::assemble);
      }

      public <E> Elements<S, T, E> beginStream(Function<? super V, Stream<E>> stream)
      {
         return new Elements<>(convertWith(stream));
      }

      /** Allow this public sort key to order by the original source property, before conversion. */
      public Property<S, T, V> sortableAs(String publicKey)
      {
         if (field == null || !builder.conditions.isEmpty())
         {
            throw new IllegalStateException("Ordering requires an unconditional named source property");
         }
         if (orderingKey != null)
         {
            throw new IllegalStateException("An ordering key is already declared for this mapping");
         }
         return new Property<>(builder, field, reader, nullSafe, Objects.requireNonNull(publicKey, "publicKey"));
      }

      public Builder<S, T> to(BiConsumer<? super T, ? super V> setter)
      {
         Objects.requireNonNull(setter, "setter");
         if (orderingKey != null)
         {
            builder.orderingMapper = builder.orderingMapper.withMapping(orderingKey, field);
         }
         if (field != null)
         {
            builder.used.add(field);
         }
         return builder.custom((target, source) -> setter.accept(target, reader.apply(source)));
      }
   }

   public static final class Nested<S, T, V>
   {
      private final Property<S, T, V> property;

      private Nested(Property<S, T, V> property)
      {
         this.property = property;
      }

      public <U> Nested<S, T, U> next(Function<? super V, ? extends U> reader)
      {
         return new Nested<>(property.nullSafe().convertWith(reader));
      }

      public Property<S, T, V> endNested()
      {
         return property;
      }
   }

   public static final class EnumProperty<S, T, E extends Enum<E>>
   {
      private final Property<S, T, E> property;

      private EnumProperty(Property<S, T, E> property)
      {
         this.property = property;
      }

      public <U extends Enum<U>> Property<S, T, U> convertTo(Class<U> type)
      {
         Objects.requireNonNull(type, "type");
         return property.nullSafe().convertWith(value -> Enum.valueOf(type, value.name()));
      }
   }

   public static final class Elements<S, T, E>
   {
      private final Property<S, T, Stream<E>> property;

      private Elements(Property<S, T, Stream<E>> property)
      {
         this.property = property;
      }

      public <U> Elements<S, T, U> assembleElementsWith(Assembler<? super E, ? extends U> assembler)
      {
         Objects.requireNonNull(assembler, "assembler");
         return convertElementsWith(assembler::assemble);
      }

      public <U> Elements<S, T, U> convertElementsWith(Function<? super E, ? extends U> converter)
      {
         Objects.requireNonNull(converter, "converter");
         return new Elements<>(property.convertWith(stream -> stream.map(converter)));
      }

      public <C> Property<S, T, C> collect(Collector<? super E, ?, C> collector)
      {
         Objects.requireNonNull(collector, "collector");
         return property.convertWith(stream -> {
            try (stream)
            {
               return stream.collect(collector);
            }
         });
      }

      public Property<S, T, List<E>> collectToList()
      {
         return collect(java.util.stream.Collectors.toUnmodifiableList());
      }
   }
}
