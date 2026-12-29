package com.filipmikolajzeglen.assemblers;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.filipmikolajzeglen.assemblers.cqrs.CommandAdapter;
import com.filipmikolajzeglen.assemblers.cqrs.Projection;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.CommandHandler;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry;
import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.OrderedResultStrategy;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.cqrs.core.QueryHandler;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQuery;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQueryHandler;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

/** The same application contract with in-memory and JPA handlers. */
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

      protected Item() {}

      Item(Add command)
      {
         code = command.code;
         label = command.label;
         minutes = command.duration.value();
      }
   }

   static final class Add extends Command<Item>
   {
      final String code;
      final String label;
      final Minutes duration;

      Add(String code, String label, Minutes duration)
      {
         this.code = code;
         this.label = label;
         this.duration = duration;
      }
   }

   static final class Find extends Query<Item>
   {
      final String code;

      Find(String code)
      {
         this.code = code;
      }
   }

   private final List<Item> rows = new ArrayList<>();
   private final EntityManager em;
   private final Dispatcher dispatcher;
   final CommandAdapter<Request, Item, Created> create;
   final Assembler<Item, Summary> summary = Assembler.of(item -> new Summary(item.itemId, item.label));
   final Assembler<Item, Detail> detail = Assembler.of(item -> new Detail(summary.assemble(item), item.minutes));

   Catalog(EntityManager em)
   {
      this.em = em;
      dispatcher = new DispatcherRegistry(List.of(new AddHandler()),
            List.of(em == null ? new FindHandler() : new DatabaseQueryHandler<Item>(em)));
      Assembler<Request, Add> input = Assembler.of(r -> new Add(r.code(), r.label(), new Minutes(r.minutes())));
      create = new CommandAdapter<>(dispatcher, input, Assembler.of(item -> new Created(item.itemId)));
   }

   <T> Projection<Item, T> search(String code, Assembler<Item, T> view)
   {
      Query<Item> query = em == null ? new Find(code)
            : DatabaseQuery.builder(Item.class).<String>property("code").equalToIfPresent(Optional.ofNullable(code)).build();
      return new Projection<>(dispatcher, query, view);
   }

   static Order sort(String key)
   {
      return switch (key)
      {
         case "name" -> new Order("label", Order.Direction.ASC);
         case "newest" -> new Order("itemId", Order.Direction.DESC);
         default -> throw new IllegalArgumentException("Unknown sort key: " + key);
      };
   }

   private final class AddHandler implements CommandHandler<Add, Item>
   {
      @Override
      public Item handle(Add command)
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

   private final class FindHandler implements QueryHandler<Find, Item>
   {
      @Override
      public <R> R handle(Find query, ResultStrategy<Item, R> strategy)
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
