package com.filipmikolajzeglen.assemblers;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/** One named mapping between two non-null values. Use optional for an absent source. */
@FunctionalInterface
public interface Assembler<S, T>
{
   T assemble(S source);

   /** Ordering keys are preserved unless the result assembler declares a translation. */
   default OrderingMapper orderingMapper()
   {
      return OrderingMapper.empty();
   }

   static <S, T> Assembler<S, T> of(Function<? super S, ? extends T> mapping)
   {
      Objects.requireNonNull(mapping, "mapping");
      return source -> Objects.requireNonNull(mapping.apply(Objects.requireNonNull(source, "source")), "result");
   }

   static <T> Assembler<T, T> identity()
   {
      return of(Function.identity());
   }

   default <U> Assembler<S, U> andThen(Assembler<? super T, ? extends U> next)
   {
      Objects.requireNonNull(next, "next");
      return of(source -> next.assemble(checked(source)));
   }

   default Optional<T> optional(Optional<? extends S> source)
   {
      return source.map(this::checked);
   }

   /** Preserve source order and duplicates in an unmodifiable list. */
   default List<T> list(List<? extends S> source)
   {
      return source.stream().map(this::checked).toList();
   }

   private T checked(S source)
   {
      return Objects.requireNonNull(assemble(Objects.requireNonNull(source, "source")), "result");
   }
}
