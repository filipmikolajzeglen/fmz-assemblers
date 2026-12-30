package com.filipmikolajzeglen.assemblers;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.filipmikolajzeglen.assemblers.cqrs.QueryAssembler;
import com.filipmikolajzeglen.cqrs.core.AutonomousQuery;
import com.filipmikolajzeglen.cqrs.core.AutonomousQueryContext;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry;
import com.filipmikolajzeglen.cqrs.core.Order;
import com.filipmikolajzeglen.cqrs.core.PagedResult;
import com.filipmikolajzeglen.cqrs.core.Query;
import com.filipmikolajzeglen.cqrs.core.ResultStrategy;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQuery;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQueryPerformer;
import com.filipmikolajzeglen.cqrs.persistence.database.PropertyBuilder.Getter;
import com.filipmikolajzeglen.values.Choice;
import com.filipmikolajzeglen.values.Input;
import jakarta.persistence.EntityManager;

/** Compiled examples ensure that Java can infer the types throughout the fluent API. */
public final class MappingExample
{
   public record Request(String label, Integer minutes, List<String> tags, String note) {}
   public record Row(String label, int minutes) {}

   public static class View
   {
      String title;
      Catalog.Minutes duration;
      List<String> tags;
      Set<String> unique;
      String caption;

      public void setTitle(String title) { this.title = title; }
      public void setDuration(Catalog.Minutes duration) { this.duration = duration; }
      public void setTags(List<String> tags) { this.tags = tags; }
      public void setUnique(Set<String> unique) { this.unique = unique; }
      public void setCaption(String caption) { this.caption = caption; }
   }

   public static Mapper<Request, View> create()
   {
      Assembler<String, String> trim = Assembler.of(String::strip);
      return StandardMapper.builder(Request.class, View.class)
            .from(Request::label).assembleWith(trim).to(View::setTitle)
            .from(Request::minutes).nullSafe().convertWith(Catalog.Minutes::new).to(View::setDuration)
            .from(Request::tags).beginStream(List::stream)
               .assembleElementsWith(trim).collectToList().to(View::setTags)
            .from(Request::tags).beginStream(List::stream)
               .assembleElementsWith(trim).collect(Collectors.toSet()).to(View::setUnique)
            .fromSource().convertWith(r -> r.label().strip() + " (" + r.tags().size() + ")").to(View::setCaption)
            .ignore(Request::note)
            .build();
   }

   record Options(Input<String> label, Choice<String> caption) {}

   static class Target
   {
      Input<String> label;
      Choice<String> caption;

      public void setLabel(Input<String> label) { this.label = label; }
      public void setCaption(Choice<String> caption) { this.caption = caption; }
   }

   static Mapper<Options, Target> options(Assembler<String, String> trim)
   {
      return StandardMapper.builder(Options.class, Target::new)
            .from(Options::label).convertWith(trim::input).to(Target::setLabel)
            .from(Options::caption).convertWith(trim::choice).to(Target::setCaption)
            .build();
   }

   public enum State { OPEN, CLOSED }
   public enum Status { CLOSED, OPEN }
   public record Owner(String name) {}
   public record Update(Owner owner, State state, List<Integer> ids) {}

   public static Mapper<Update, View> update()
   {
      return StandardMapper.builder(Update.class, View.class)
            .conditional(change -> change.state() != null)
               .check(change -> !change.ids().isEmpty())
               .fromEnum(Update::state).convertTo(Status.class).convertWith(Status::name).to(View::setCaption)
               .conditional(change -> change.owner() != null)
                  .fromNested(Update::owner).next(Owner::name).endNested().to(View::setTitle)
               .endConditional()
            .endConditional()
            .from(Update::ids).beginStream(List::stream)
               .convertElementsWith(String::valueOf).collectToList().to(View::setTags)
            .build();
   }

   static class Base
   {
      private final String label = "title";
      public String getLabel() { return label; }
   }

   static final class Bean extends Base
   {
      static final String KIND = "sample";
      transient Object cache;
      private final boolean active = true;
      public boolean isActive() { return active; }
      public String displayName() { return getLabel() + "!"; }
   }

   static String bean()
   {
      return StandardMapper.builder(Bean.class, View::new)
            .configureWith(b -> b.from(Base::getLabel).to(View::setTitle))
            .fromUnhandled(Bean::displayName).to(View::setCaption)
            .ignore(Bean::isActive)
            .custom((target, source) -> target.title += target.caption)
            .build().assemble(new Bean()).title;
   }

   /** Internal callers can use this query without a separate performer or assembler. */
   static final class FindServicesQuery extends AutonomousQuery<Catalog.Item>
   {
      private final boolean active;
      private final Input<Collection<Getter<Catalog.Item, ?>>> columns;

      private FindServicesQuery(boolean active, Collection<Getter<Catalog.Item, ?>> columns)
      {
         this.active = active;
         this.columns = Input.omittedIfNull(columns).map(List::copyOf);
      }

      static FindServicesQuery of(boolean active)
      {
         return new FindServicesQuery(active, null);
      }

      @Override
      protected <R> R perform(AutonomousQueryContext context, ResultStrategy<Catalog.Item, R> resultStrategy)
      {
         var query = DatabaseQuery.builder(Catalog.Item.class)
               .optionally().columns(columns)
               .property(Catalog.Item::isActive).equalTo(active)
               .orderBy(Catalog.Item::getLabel, Order.Direction.ASC)
               .build();
         return context.perform(query, resultStrategy);
      }
   }

   static final class FindServicesQueryDTO extends Query<View>
   {
      final boolean active;

      FindServicesQueryDTO(boolean active)
      {
         this.active = active;
      }
   }

   record FindServicesQueryAssembler(ServiceViewAssembler resultAssembler)
         implements QueryAssembler<FindServicesQueryDTO, Catalog.Item, View>
   {
      @Override
      public FindServicesQuery assemble(FindServicesQueryDTO request)
      {
         return new FindServicesQuery(request.active, List.of(Catalog.Item::getLabel, Catalog.Item::getMinutes));
      }
   }

   static final class ServiceViewAssembler extends StandardMapper<Catalog.Item, View>
   {
      ServiceViewAssembler()
      {
         super(builder(Catalog.Item.class, View.class)
               .ignore("itemId").ignore("revision").ignore(Catalog.Item::getCode).ignore(Catalog.Item::isActive)
               .from(Catalog.Item::getLabel).sortableAs("title").to(View::setTitle)
               .from(Catalog.Item::getMinutes).sortableAs("duration").convertWith(Catalog.Minutes::new).to(View::setDuration));
      }
   }

   final FindServicesQueryAssembler assembler = new FindServicesQueryAssembler(new ServiceViewAssembler());
   final Dispatcher dispatcher;

   MappingExample(EntityManager em)
   {
      dispatcher = new DispatcherRegistry(List.of(), List.of(new DatabaseQueryPerformer<>(em), assembler));
   }

   PagedResult<View> project()
   {
      var query = new FindServicesQueryDTO(true);
      var strategy = ResultStrategy.<View>paged(0, 20).orderedBy("title", Order.Direction.DESC);
      return dispatcher.perform(query, strategy);
   }
}
