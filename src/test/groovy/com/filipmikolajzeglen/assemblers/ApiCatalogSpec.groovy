package com.filipmikolajzeglen.assemblers.cqrs

import com.filipmikolajzeglen.cqrs.core.*
import spock.lang.Specification

class ApiCatalogSpec extends Specification {
   static class ReadQueryDTO extends Query<String> {}
   static class ReadQuery extends Query<String> {}
   static class CreateCommand extends Command<String> {}

   @ApiOperation(value='entity.read', groups=['entity.all'], target=ReadQuery,
         rest=['GET /items/{id}'], grpc=['/example.v1.Entities/Read'])
   static class ReadQueryAssembler implements QueryAssembler<ReadQueryDTO, String, String> {
      ReadQuery assemble(ReadQueryDTO dto) { new ReadQuery() }
      com.filipmikolajzeglen.assemblers.Assembler<String,String> resultAssembler() { null }
   }

   def "proxy target metadata and the fluent builder produce the same catalog"() {
      given:
      def actual = ApiCatalog.builder().discover([new Object()], { ReadQueryAssembler }).build()
      def manual = ApiCatalog.builder().operation(ReadQueryDTO, 'entity.read', {
         it.target(ReadQuery).groups('entity.all').rest('GET /items/{id}').grpc('/example.v1.Entities/Read')
      }).build()

      expect:
      actual.find(ReadQueryDTO).get() == manual.find(ReadQueryDTO).get()
      actual.find(ReadQuery).empty
   }

   def "fail at registration on conflicting contracts or routes"() {
      when:
      def entries = ApiCatalog.builder().discover([new ReadQueryAssembler()], { it.class })
      entries.operation(type, id, { it.rest(route) }).build()

      then:
      thrown(IllegalArgumentException)

      where:
      type          | id              | route
      ReadQueryDTO  | 'other.read'    | 'GET /other'
      CreateCommand | 'entity.read'   | 'POST /items'
      CreateCommand | 'entity.create' | 'GET /items/{id}'
      CreateCommand | 'entity.create' | 'POST /items/**'
   }
}
