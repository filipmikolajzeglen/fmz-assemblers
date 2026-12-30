package com.filipmikolajzeglen.assemblers

import com.filipmikolajzeglen.cqrs.core.Order
import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import jakarta.persistence.OptimisticLockException
import org.hibernate.SessionFactory
import org.hibernate.cfg.Configuration
import org.hibernate.exception.ConstraintViolationException
import org.testcontainers.containers.PostgreSQLContainer
import spock.lang.Shared
import spock.lang.Specification

import static com.filipmikolajzeglen.assemblers.Catalog.*

class ProjectionSpec extends Specification {

   @Shared PostgreSQLContainer postgres = new PostgreSQLContainer('postgres:16-alpine')
   @Shared SessionFactory factory

   def setupSpec() {
      postgres.start()
      factory = new Configuration()
            .addAnnotatedClass(Item)
            .setProperty('jakarta.persistence.jdbc.url', postgres.jdbcUrl)
            .setProperty('jakarta.persistence.jdbc.user', postgres.username)
            .setProperty('jakarta.persistence.jdbc.password', postgres.password)
            .setProperty('hibernate.hbm2ddl.auto', 'create-drop')
            .setProperty('hibernate.generate_statistics', 'true')
            .buildSessionFactory()
   }

   def cleanupSpec() {
      factory?.close()
      postgres.stop()
   }

   def "project only requested rows with the same ordering and metadata on #backend"() {
      given:
      def em = backend == 'PostgreSQL' ? factory.createEntityManager() : null
      em?.transaction?.begin()
      def catalog = new Catalog(em)
      def ids = ['C', 'A', 'B', 'A'].withIndex().collect { label, index ->
         catalog.create.execute(new Request("S$index", label, 30)).id()
      }
      em?.clear()
      def dispatcher = catalog.dispatcher
      def mapped = catalog.mappedSummaries
      def many = new SummaryQueryDTO(null)
      def one = new DetailQueryDTO('S2')
      def empty = new SummaryQueryDTO('missing')
      def stats = factory.statistics
      stats.clear()

      expect:
      dispatcher.perform(many, ResultStrategy.count()) == 4L
      dispatcher.perform(many, ResultStrategy.exist())
      !dispatcher.perform(empty, ResultStrategy.exist())
      mapped.empty
      !em || stats.prepareStatementCount == 3
      !em || stats.entityLoadCount == 0
      dispatcher.perform(one, ResultStrategy.single()) == new Detail(new Summary(ids[2], 'B'), 30)
      dispatcher.perform(one, ResultStrategy.optional()).get() == dispatcher.perform(one, ResultStrategy.single())
      dispatcher.perform(empty, ResultStrategy.optional()).isEmpty()
      dispatcher.perform(empty, ResultStrategy.first()).isEmpty()

      when:
      stats.clear()
      def page = dispatcher.perform(many, ResultStrategy.paged(1, 2).orderedByAsc('name'))

      then:
      page.content*.id() == ids[2, 0]
      [page.page, page.size, page.totalElements, page.totalPages] == [1, 2, 4L, 2]
      mapped == ids[2, 0]
      !em || stats.prepareStatementCount == 2

      when:
      stats.clear()
      mapped.clear()
      def slice = dispatcher.perform(many, ResultStrategy.sliced(1, 2).orderedByAsc('name'))

      then:
      slice.content*.id() == ids[3, 2]
      [slice.offset, slice.limit, slice.hasNext] == [1, 2, true]
      mapped == ids[3, 2]
      !em || stats.prepareStatementCount == 1
      !dispatcher.perform(many, ResultStrategy.sliced(2, 2).orderedByAsc('name')).hasNext
      dispatcher.perform(many, ResultStrategy.paged(5, 2)).content.empty
      dispatcher.perform(many, ResultStrategy.first().orderedByAsc('name')).get().id() == ids[1]
      dispatcher.perform(many, ResultStrategy.first().orderedByAsc('name').orderedByDesc('newest')).get().id() == ids[3]
      dispatcher.perform(many, ResultStrategy.all().orderedByAsc('name'))*.id() == ids[1, 3, 2, 0]
      dispatcher.perform(many, ResultStrategy.all())*.id() == ids

      when:
      mapped.clear()
      em?.clear()
      stats.clear()
      dispatcher.perform(many, ResultStrategy.optional())

      then:
      thrown(IllegalStateException)
      mapped.empty
      !em || stats.entityLoadCount == 2

      when:
      em?.clear()
      stats.clear()
      dispatcher.perform(many, ResultStrategy.single())

      then:
      thrown(IllegalStateException)
      mapped.empty
      !em || stats.entityLoadCount == 2

      when:
      dispatcher.perform(empty, ResultStrategy.single())

      then:
      thrown(NoSuchElementException)

      cleanup:
      if (em?.transaction?.active) em.transaction.rollback()
      em?.close()

      where:
      backend << ['memory', 'PostgreSQL']
   }

   def "reject invalid duration before persistence and refuse internal sort properties"() {
      given:
      def catalog = new Catalog(null)

      when:
      catalog.create.execute(new Request('A', 'Test', 0))

      then:
      thrown(IllegalArgumentException)
      catalog.dispatcher.perform(new SummaryQueryDTO(null), ResultStrategy.count()) == 0

      when:
      catalog.dispatcher.perform(new SummaryQueryDTO(null), ResultStrategy.all().orderedByAsc('revision'))

      then:
      thrown(IllegalArgumentException)
   }

   def "duplicate codes fail in PostgreSQL and the transaction leaves no partial writes"() {
      given:
      def em = factory.createEntityManager()
      def catalog = new Catalog(em)
      em.transaction.begin()

      when:
      2.times { catalog.create.execute(new Request('DUP', 'Label', 10)) }

      then:
      thrown(ConstraintViolationException)

      when:
      em.transaction.rollback()
      em.clear()

      then:
      !catalog.dispatcher.perform(new SummaryQueryDTO('DUP'), ResultStrategy.exist())

      cleanup:
      if (em.transaction.active) em.transaction.rollback()
      em.close()
   }

   def "a concurrent change cannot be overwritten by a stale service revision"() {
      given:
      def first = factory.createEntityManager()
      def second = factory.createEntityManager()
      first.transaction.begin()
      def id = new Catalog(first).create.execute(new Request('VERSION', 'Old', 30)).id()
      first.transaction.commit()
      second.transaction.begin()
      def stale = second.find(Item, id)
      first.transaction.begin()
      first.find(Item, id).label = 'Current'
      first.transaction.commit()

      when:
      stale.label = 'Stale'
      second.flush()

      then:
      thrown(OptimisticLockException)
      first.clear()
      first.find(Item, id).label == 'Current'

      cleanup:
      if (second.transaction.active) second.transaction.rollback()
      if (first.transaction.active) first.transaction.rollback()
      first.transaction.begin()
      first.createQuery("delete from CatalogItem where code = 'VERSION'").executeUpdate()
      first.transaction.commit()
      first.close()
      second.close()
   }

   def "map a two-column entity query to a typed DTO page with the ordinary dispatcher"() {
      given:
      def em = factory.createEntityManager()
      em.transaction.begin()
      def catalog = new Catalog(em)
      catalog.create.execute(new Request('SLIM', 'Consultation', 45))
      catalog.create.execute(new Request('SECOND', 'Assessment', 20))
      def disabled = catalog.create.execute(new Request('INACTIVE', 'Disabled', 15))
      em.find(Item, disabled.id()).active = false
      em.flush()
      def example = new MappingExample(em)
      em.clear()
      factory.statistics.clear()

      when: 'an internal query without columns returns managed entities'
      def full = example.dispatcher.perform(MappingExample.FindServicesQuery.of(true), ResultStrategy.all())

      then:
      full*.code == ['SECOND', 'SLIM']
      full.every { em.contains(it) }

      when: 'the input assembler selects only the two fields used by the view'
      em.clear()
      factory.statistics.clear()
      def internal = example.assembler.assemble(new MappingExample.FindServicesQueryDTO(true))
      def rows = example.dispatcher.perform(internal, ResultStrategy.all())

      then:
      rows*.label == ['Assessment', 'Consultation']
      rows*.minutes == [20, 45]
      rows.every { it instanceof Item && it.itemId == null && it.code == null && !em.contains(it) }
      factory.statistics.prepareStatementCount == 1
      factory.statistics.entityLoadCount == 0

      when: 'the public request maps both input and output'
      factory.statistics.clear()
      def page = example.project()
      def view = page.content.first()

      then:
      page.totalElements == 2L
      page.size == 20
      view.title == 'Consultation'
      view.duration.value() == 45
      factory.statistics.prepareStatementCount == 2
      factory.statistics.entityLoadCount == 0

      when:
      factory.statistics.clear()
      def query = new MappingExample.FindServicesQueryDTO(true)
      def strategy = ResultStrategy.sliced(0, 1).orderedBy('title', Order.Direction.ASC)
      def slice = example.dispatcher.perform(query, strategy)

      then:
      slice.content*.title == ['Assessment']
      slice.hasNext
      factory.statistics.prepareStatementCount == 1
      factory.statistics.entityLoadCount == 0

      when:
      factory.statistics.clear()
      def byDuration = example.dispatcher.perform(query, ResultStrategy.all().orderedByDesc('duration'))

      then:
      byDuration*.title == ['Consultation', 'Assessment']
      byDuration*.duration*.value() == [45, 20]
      factory.statistics.prepareStatementCount == 1
      factory.statistics.entityLoadCount == 0

      when: 'the input assembler passes false through to the internal filter'
      def inactive = new MappingExample.FindServicesQueryDTO(false)

      then:
      example.dispatcher.perform(inactive, ResultStrategy.single()).title == 'Disabled'
      example.dispatcher.perform(inactive, ResultStrategy.count()) == 1L
      example.dispatcher.perform(inactive, ResultStrategy.exist())

      when:
      factory.statistics.clear()
      example.dispatcher.perform(query, ResultStrategy.all().orderedByAsc('code'))

      then:
      thrown(IllegalArgumentException)
      factory.statistics.prepareStatementCount == 0

      cleanup:
      if (em.transaction.active) em.transaction.rollback()
      em.close()
   }
}
