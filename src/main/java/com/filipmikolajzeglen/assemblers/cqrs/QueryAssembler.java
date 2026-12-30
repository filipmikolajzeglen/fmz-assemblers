package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.cqrs.core.AutonomousQueryContext;
import com.filipmikolajzeglen.cqrs.core.DelegatingQueryPerformer;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;

/**
 * An input assembler registered directly as the performer of the public query Q.
 * The application supplies the I to O result assembler, typically as a record component.
 */
public interface QueryAssembler<Q extends Query<O>, I, O> extends Assembler<Q, Query<I>>, DelegatingQueryPerformer<Q, O>
{
   Assembler<I, O> resultAssembler();

   @Override
   default <R> R perform(AutonomousQueryContext context, Q query, ResultStrategy<O, R> strategy)
   {
      Query<I> internal = Objects.requireNonNull(assemble(query), "internal query");
      if (query.getClass().isInstance(internal))
      {
         throw new IllegalArgumentException("Expected a distinct internal query for " + query.getClass().getName());
      }
      var result = Objects.requireNonNull(resultAssembler(), "result assembler");
      return context.perform(internal, strategy.<I>transformed(result::assemble, result::list, result.orderingMapper()));
   }
}
