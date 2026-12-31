package com.filipmikolajzeglen.assemblers

import com.filipmikolajzeglen.assemblers.cqrs.AssemblingQueryPerformer
import com.filipmikolajzeglen.assemblers.cqrs.QueryAssembler
import com.filipmikolajzeglen.cqrs.core.*
import spock.lang.Specification

class AssemblingQueryPerformerSpec extends Specification {

   static class FindQuery extends Query<String> {
      List<Integer> values
   }

   static class InternalQuery extends AutonomousQuery<Integer> {
      List<Integer> values

      @Override
      protected <R> R perform(AutonomousQueryContext context, ResultStrategy<Integer, R> strategy) {
         return strategy.expand(values)
      }
   }

   static class LabelAssembler implements Assembler<Integer, String> {
      List<Integer> singles = []
      List<List<Integer>> batches = []

      OrderingMapper orderingMapper() {
         return OrderingMapper.map([title: 'column_title']).asStrict()
      }

      String assemble(Integer n) {
         singles << n
         return "v$n".toString()
      }

      List<String> list(List<? extends Integer> rows) {
         batches << rows
         return rows.collect { "v$it".toString() }
      }
   }

   static record FindQueryAssembler(LabelAssembler resultAssembler)
         implements QueryAssembler<FindQuery, Integer, String> {
      InternalQuery assemble(FindQuery request) {
         return new InternalQuery(values: request.values)
      }
   }

   private final LabelAssembler labels = new LabelAssembler()
   private final List requests = []
   private Dispatcher dispatcher

   void setup() {
      def performer = new FindQueryAssembler(labels)
      def trace = { query, strategy, next ->
         def order = strategy instanceof OrderedResultStrategy ? strategy.orders : []
         requests << [query.class, order*.property, order*.direction]
         return next.invoke(strategy)
      } as QueryInterceptor
      dispatcher = new DispatcherDecorator(new DispatcherRegistry([], [performer]), [], [trace])
   }

   def "dispatch both queries through interceptors and translate ordering only for the internal query"() {
      given:
      def query = new FindQuery(values: [1, 2, 3, 4, 5])
      def strategy = ResultStrategy.paged(1, 2).orderedBy('title', Order.Direction.DESC)

      when:
      def page = dispatcher.perform(query, strategy)

      then:
      page.content == ['v3', 'v4']
      page.totalElements == 5 && page.totalPages == 3 && page.page == 1
      requests == [[FindQuery, ['title'], [Order.Direction.DESC]], [InternalQuery, ['column_title'], [Order.Direction.DESC]]]
      strategy.orders*.property == ['title']
      labels.batches == [[3, 4]]
      labels.singles.empty
   }

   def "preserve slice lookahead, order and duplicates while mapping only visible rows"() {
      given:
      def query = new FindQuery(values: [4, 2, 2, 1])

      when:
      def slice = dispatcher.perform(query, ResultStrategy.sliced(1, 2))

      then:
      slice.content == ['v2', 'v2']
      slice.hasNext && slice.offset == 1 && slice.limit == 2
      dispatcher.perform(query, ResultStrategy.all()) == ['v4', 'v2', 'v2', 'v1']
      labels.batches == [[2, 2], [4, 2, 2, 1]]
      labels.singles.empty
   }

   def "only map a single item for single, optional and first"() {
      expect:
      dispatcher.perform(new FindQuery(values: [1]), ResultStrategy.single()) == 'v1'
      dispatcher.perform(new FindQuery(values: [2]), ResultStrategy.optional()).get() == 'v2'
      dispatcher.perform(new FindQuery(values: [3, 4]), ResultStrategy.first()).get() == 'v3'
      labels.singles == [1, 2, 3]
      labels.batches.empty
   }

   def "counts, existence, absent rows and invalid cardinality do not trigger result assemblers"() {
      given:
      def query = new FindQuery(values: [1, 2])
      def empty = new FindQuery(values: [])

      expect:
      dispatcher.perform(query, ResultStrategy.count()) == 2L
      dispatcher.perform(query, ResultStrategy.exist())
      !dispatcher.perform(empty, ResultStrategy.exist())
      dispatcher.perform(empty, ResultStrategy.all()).empty
      dispatcher.perform(empty, ResultStrategy.optional()).empty
      dispatcher.perform(query, ResultStrategy.paged(2, 2)).content.empty

      when:
      dispatcher.perform(query, strategy)

      then:
      thrown(IllegalStateException)
      labels.singles.empty
      labels.batches.empty

      where:
      strategy << [ResultStrategy.single(), ResultStrategy.optional()]
   }

   def "explicit registrations using the older performer still work"() {
      given:
      def queries = { FindQuery q -> new InternalQuery(values: q.values) } as Assembler
      def performer = OperationRegistration.query(FindQuery, new AssemblingQueryPerformer(queries, labels))
      def registry = new DispatcherRegistry([], [performer])

      expect:
      registry.perform(new FindQuery(values: [7]), ResultStrategy.single()) == 'v7'
   }

   def "a second binding for the same public query fails at startup"() {
      when:
      new DispatcherRegistry([], [new FindQueryAssembler(labels), new FindQueryAssembler(labels)])

      then:
      thrown(IllegalArgumentException)
   }

   def "a cursor crosses the DTO boundary unchanged while the assembler translates ordering"() {
      given:
      def backend = Mock(Dispatcher)
      def context = new AutonomousQueryContext(backend)
      def performer = new FindQueryAssembler(labels)
      def strategy = ResultStrategy.cursor(2, 'before').orderedByAsc('title')

      when:
      def result = performer.perform(context, new FindQuery(values: [1,2,3]), strategy)

      then:
      1 * backend.perform(_ as InternalQuery, _) >> { internal, window ->
         assert window.cursor == 'before'
         assert window.orders*.property == ['column_title']
         window.expandCursor([1, 2], 'earlier', 'after')
      }
      result.previousCursor == 'earlier'
      result.nextCursor == 'after'
      result.content == ['v1','v2']
      labels.batches == [[1,2]]
      labels.singles.empty
   }
}
