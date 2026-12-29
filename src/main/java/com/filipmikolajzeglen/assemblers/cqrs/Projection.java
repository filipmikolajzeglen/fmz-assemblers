package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.OrderedResultStrategy;
import com.filipmikolajzeglen.cqrs.core.PagedResult;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import com.filipmikolajzeglen.cqrs.core.SliceResult;

/**
 * Execute a query with a fresh strategy per call. Sorting and pagination belong to the query handler.
 * Only materialized elements are mapped, after the dispatcher returns.
 */
public record Projection<I, O>(Dispatcher dispatcher, Query<I> query, Assembler<I, O> assembler)
{
   public Projection
   {
      Objects.requireNonNull(dispatcher, "dispatcher");
      Objects.requireNonNull(query, "query");
      Objects.requireNonNull(assembler, "assembler");
   }

   public O single()
   {
      I item = dispatcher.perform(query, ResultStrategy.single());
      return Objects.requireNonNull(assembler.assemble(Objects.requireNonNull(item, "item")), "output");
   }

   public Optional<O> optional()
   {
      return assembler.optional(dispatcher.perform(query, ResultStrategy.optional()));
   }

   public boolean exists()
   {
      return dispatcher.perform(query, ResultStrategy.exist());
   }

   public long count()
   {
      return dispatcher.perform(query, ResultStrategy.count());
   }

   public Optional<O> first(Order... orders)
   {
      return assembler.optional(perform(ResultStrategy.first(), orders));
   }

   public List<O> all(Order... orders)
   {
      return assembler.list(perform(ResultStrategy.all(), orders));
   }

   public PagedResult<O> paged(int page, int size, Order... orders)
   {
      PagedResult<I> result = perform(ResultStrategy.paged(page, size), orders);
      return new PagedResult<>(assembler.list(result.getContent()), result.getPage(), result.getSize(),
            result.getTotalElements(), result.getTotalPages());
   }

   public SliceResult<O> sliced(int offset, int limit, Order... orders)
   {
      SliceResult<I> result = perform(ResultStrategy.sliced(offset, limit), orders);
      return new SliceResult<>(assembler.list(result.getContent()), result.getOffset(), result.getLimit(),
            result.isHasNext());
   }

   private <R> R perform(OrderedResultStrategy<I, R> strategy, Order[] orders)
   {
      for (Order order : orders)
      {
         String property = Objects.requireNonNull(order.getProperty(), "property");
         strategy = switch (order.getDirection())
         {
            case ASC -> strategy.orderedByAsc(property);
            case DESC -> strategy.orderedByDesc(property);
         };
      }
      return dispatcher.perform(query, strategy);
   }
}
