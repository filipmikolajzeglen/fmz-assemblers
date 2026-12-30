package com.filipmikolajzeglen.assemblers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.filipmikolajzeglen.assemblers.cqrs.CommandAdapter;
import com.filipmikolajzeglen.assemblers.cqrs.QueryAssembler;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.CommandExecutor;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry;
import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.OrderedResultStrategy;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.cqrs.core.QueryPerformer;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQuery;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQueryPerformer;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

/** The same application contract with in-memory and JPA implementations. */
final class Catalog
{
   record Request(String code, String label, int minutes) {}
   record Minutes(int value)
   {
      Minutes
      {
         if (value < 1 || value > 1440)
         {
            throw new IllegalArgumentException("minutes");
         }
      }
   }
   record Created(long id) {}
   record Summary(long id, String label) {}
   record Detail(Summary service, int minutes) {}

   @Entity(name = "CatalogItem")
   static class Item
   {
      @Id @GeneratedValue Long itemId;
      @Version long revision;
      @Column(unique = true, nullable = false) String code;
      String label;
      int minutes;
      boolean active = true;

      public boolean isActive() { return active; }
      public String getLabel() { return label; }
      public int getMinutes() { return minutes; }
      public String getCode() { return code; }

      protected Item() {}

      Item(AddCommand command)
      {
         code = command.code;
         label = command.label;
         minutes = command.duration.value();
      }
   }

   static final class AddCommand extends Command<Item>
   {
      final String code;
      final String label;
      final Minutes duration;

      AddCommand(String code, String label, Minutes duration)
      {
         this.code = code;
         this.label = label;
         this.duration = duration;
      }
   }

   static final class FindQuery extends Query<Item>
   {
      final String code;

      FindQuery(String code)
      {
         this.code = code;
      }
   }

   private final List<Item> rows = new ArrayList<>();
   private final EntityManager em;
   final Dispatcher dispatcher;
   final List<Long> mappedSummaries = new ArrayList<>();
   final CommandAdapter<Request, Item, Created> create;
   final Assembler<Item, Summary> summary = Assembler.of(item -> new Summary(item.itemId, item.label));
   final Assembler<Item, Detail> detail = Assembler.of(item -> new Detail(summary.assemble(item), item.minutes));

   Catalog(EntityManager em)
   {
      this.em = em;
      QueryPerformer<?, ?> find = em == null ? new FindQueryPerformer() : new DatabaseQueryPerformer<Item>(em);
      dispatcher = new DispatcherRegistry(List.of(new AddCommandExecutor()), List.of(find,
            new SummaryQueryAssembler(), new DetailQueryAssembler()));
      Assembler<Request, AddCommand> input = Assembler.of(r -> new AddCommand(r.code(), r.label(), new Minutes(r.minutes())));
      create = new CommandAdapter<>(dispatcher, input, Assembler.of(item -> new Created(item.itemId)));
   }

   static final class SummaryQueryDTO extends Query<Summary>
   {
      final String code;

      SummaryQueryDTO(String code)
      {
         this.code = code;
      }
   }

   static final class DetailQueryDTO extends Query<Detail>
   {
      final String code;

      DetailQueryDTO(String code)
      {
         this.code = code;
      }
   }

   private Query<Item> search(String code)
   {
      return em == null ? new FindQuery(code)
            : DatabaseQuery.builder(Item.class).property(Item::getCode).equalToIfPresent(Optional.ofNullable(code)).build();
   }

   private final class SummaryQueryAssembler implements QueryAssembler<SummaryQueryDTO, Item, Summary>
   {
      private final Assembler<Item, Summary> output = new Assembler<>()
      {
         @Override
         public Summary assemble(Item item)
         {
            mappedSummaries.add(item.itemId);
            return summary.assemble(item);
         }

         @Override
         public OrderingMapper orderingMapper()
         {
            return OrderingMapper.empty().withMapping("name", "label").withMapping("newest", "itemId").asStrict();
         }
      };

      @Override public Query<Item> assemble(SummaryQueryDTO query) { return search(query.code); }
      @Override public Assembler<Item, Summary> resultAssembler() { return output; }
   }

   private final class DetailQueryAssembler implements QueryAssembler<DetailQueryDTO, Item, Detail>
   {
      @Override public Query<Item> assemble(DetailQueryDTO query) { return search(query.code); }
      @Override public Assembler<Item, Detail> resultAssembler() { return detail; }
   }

   private final class AddCommandExecutor implements CommandExecutor<AddCommand, Item>
   {
      @Override
      public Item execute(AddCommand command)
      {
         Item item = new Item(command);
         if (em == null)
         {
            if (rows.stream().anyMatch(existing -> Objects.equals(existing.code, item.code)))
            {
               throw new IllegalArgumentException("Duplicate code");
            }
            item.itemId = rows.size() + 1L;
            rows.add(item);
         }
         else
         {
            em.persist(item);
            em.flush();
         }
         return item;
      }
   }

   private final class FindQueryPerformer implements QueryPerformer<FindQuery, Item>
   {
      @Override
      public <R> R perform(FindQuery query, ResultStrategy<Item, R> strategy)
      {
         Comparator<Item> comparator = (a, b) -> 0;
         if (strategy instanceof OrderedResultStrategy<?, ?> ordered)
         {
            for (Order order : ordered.getOrders())
            {
               Comparator<Item> key = switch (order.getProperty())
               {
                  case "label" -> Comparator.comparing(item -> item.label);
                  case "itemId" -> Comparator.comparing(item -> item.itemId);
                  default -> throw new IllegalArgumentException(order.getProperty());
               };
               comparator = comparator.thenComparing(order.getDirection() == Order.Direction.ASC ? key : key.reversed());
            }
         }
         return strategy.expand(rows.stream()
               .filter(item -> query.code == null || query.code.equals(item.code))
               .sorted(comparator.thenComparing(item -> item.itemId)).toList());
      }
   }
}
