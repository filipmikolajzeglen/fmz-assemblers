package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.assemblers.OrderingMapper;
import com.filipmikolajzeglen.cqrs.core.AutonomousQueryContext;
import com.filipmikolajzeglen.cqrs.core.DelegatingQueryHandler;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;

/**
 * Register a concrete subclass to infer its public query type, or supply an explicit key via HandlerRegistration.
 * The dispatcher provides the nested invocation context. No circular bean reference is required.
 */
public class AssemblingQueryHandler<Q extends Query<O>, I, O> implements DelegatingQueryHandler<Q, O>
{
   private final Assembler<Q, ? extends Query<I>> queryAssembler;
   private final Assembler<I, O> resultAssembler;
   private final OrderingMapper orderingMapper;

   public AssemblingQueryHandler(Assembler<Q, ? extends Query<I>> queryAssembler, Assembler<I, O> resultAssembler)
   {
      this(queryAssembler, resultAssembler, resultAssembler.orderingMapper());
   }

   public AssemblingQueryHandler(Assembler<Q, ? extends Query<I>> queryAssembler, Assembler<I, O> resultAssembler,
         OrderingMapper orderingMapper)
   {
      this.queryAssembler = Objects.requireNonNull(queryAssembler, "queryAssembler");
      this.resultAssembler = Objects.requireNonNull(resultAssembler, "resultAssembler");
      this.orderingMapper = Objects.requireNonNull(orderingMapper, "orderingMapper");
   }

   @Override
   public <R> R handle(AutonomousQueryContext context, Q query, ResultStrategy<O, R> strategy)
   {
      Query<I> internal = Objects.requireNonNull(queryAssembler.assemble(query), "internal query");
      ResultStrategy<I, R> transformed = strategy.transformed(resultAssembler::assemble, resultAssembler::list, orderingMapper);
      return context.perform(internal, transformed);
   }
}
