package com.filipmikolajzeglen.assemblers

import spock.lang.Specification

import static com.filipmikolajzeglen.assemblers.MappingExample.*

class StandardMapperSpec extends Specification {

   def "compile typed mappings for nested values, conversions, collections and computed properties"() {
      given:
      def mapper = create()
      def input = new Request(' Test ', 15, [' X', 'Y ', 'X'], 'internal')
      def result = mapper.assemble(input)

      expect:
      result.title == 'Test'
      result.duration.value() == 15
      result.tags == ['X', 'Y', 'X']
      result.unique == ['X', 'Y'] as Set
      result.caption == 'Test (3)'
      mapper.list([input, input]).size() == 2
      !mapper.assemble(input).is(result)
   }

   def "nullSafe bypasses the converter and clears a previous target value when filling"() {
      given:
      def mapper = create()
      def target = mapper.fillOrAssemble(null, new Request('Old', 30, [], 'note'))

      when:
      def same = mapper.fillOrAssemble(target, new Request('New', null, [], 'note'))

      then:
      same.is(target)
      same.title == 'New'
      same.duration == null
      same.tags.empty
   }

   def "domain validation failures propagate unchanged"() {
      when:
      create().assemble(new Request('New', 0, [], null))

      then:
      def ex = thrown(IllegalArgumentException)
      ex.message == 'minutes'
   }

   def "JavaBean getter names, inherited fields and computed readers work with supplier factories"() {
      expect:
      bean() == 'titletitle!'
   }

   def "fail during construction for #caseName"() {
      given:
      def builder = StandardMapper.builder(Row, View).from('label', { it.label() }).to({ target, title -> target.title = title })

      when:
      configure(builder).build()

      then:
      def error = thrown(IllegalStateException)
      error.message.contains(message)

      where:
      caseName               | configure                                                    | message
      'new field'            | { it }                                                       | 'missing=[minutes]'
      'obsolete declaration' | { it.ignore('minutes').ignore('secret') }                    | 'stale=[secret]'
      'overlap'              | { it.ignore('minutes').ignore('label') }                     | 'usedAndIgnored=[label]'
      'computed only'        | { it.fromUnhandled({ row -> row.minutes() }).to({ t, v -> }) } | 'missing=[minutes]'
   }

   def "building takes an immutable snapshot of the ordered mappings"() {
      given:
      def builder = StandardMapper.builder(Row, View).ignore('label').ignore('minutes')
      def early = builder.build()
      def later = builder.custom({ target, row -> target.title = 'later' }).build()
      def row = new Row('sample', 20)

      expect:
      !early.assemble(row).title
      later.assemble(row).title == 'later'
   }

   def "conditional groups skip source readers and preserve existing fields, mapping enums by name"() {
      given:
      def mapper = update()
      def target = mapper.assemble(new Update(new Owner('first'), State.OPEN, [1, 2]))

      expect:
      target.title == 'first'
      target.caption == 'OPEN'
      target.tags == ['1', '2']

      when:
      mapper.fill(target, new Update(null, State.CLOSED, [3]))

      then:
      target.title == 'first'
      target.caption == 'CLOSED'
      target.tags == ['3']

      when:
      mapper.fill(target, new Update(new Owner('other'), null, []))

      then:
      target.title == 'first'
      target.caption == 'CLOSED'
      target.tags.empty

      when:
      mapper.assemble(new Update(null, State.OPEN, []))

      then:
      thrown(IllegalStateException)
   }

   def "reject an unbalanced conditional at definition time"() {
      given:
      def builder = StandardMapper.builder(Row, View).ignore('label').ignore('minutes')

      when:
      action(builder)

      then:
      thrown(IllegalStateException)

      where:
      action << [{ it.endConditional() }, { it.conditional({ true }).build() }]
   }

   def "scope field validation to a select and detect accidental reads of omitted columns"() {
      given:
      def builder = StandardMapper.builder(Row, View)
            .selectedFields(['label'])
            .from('label', { row -> row.label() }).to({ target, title -> target.title = title })

      expect:
      builder.build().assemble(new Row('selected', 20)).title == 'selected'

      when:
      builder.from('minutes', { row -> row.minutes() }).to({ t, value -> }).build()

      then:
      def e = thrown(IllegalStateException)
      e.message.contains('stale=[minutes]')
   }

   def "reject a misspelled field or a missing mapping with a full selection"() {
      when:
      StandardMapper.builder(Row, View).selectedFields(fields).ignore('label').build()

      then:
      thrown(IllegalStateException)

      where:
      fields << [['unknown'], []]
   }

   def "ordering aliases use the original field even when a value is converted into a value object"() {
      given:
      def assembler = new ServiceViewAssembler()

      expect:
      assembler.orderingMapper().apply('title') == 'label'
      assembler.orderingMapper().apply('duration') == 'minutes'

      when: 'internal names are not automatically exposed as public keys'
      assembler.orderingMapper().apply('minutes')

      then:
      thrown(IllegalArgumentException)
   }

   def "a computed value has no implicit database sort and duplicate keys are rejected"() {
      given:
      def builder = StandardMapper.builder(Row, View)
            .from('label', { row -> row.label() }).sortableAs('title').to({ t, value -> t.title = value })

      when:
      builder.fromSource().sortableAs('caption')

      then:
      thrown(IllegalStateException)

      when:
      builder.from('minutes', { row -> row.minutes() }).sortableAs('title').to({ t, value -> })

      then:
      thrown(IllegalArgumentException)
   }

   def "default aliases are immutable and strict mode is local to the selected view"() {
      given:
      def aliases = [title: 'label']
      def mapper = OrderingMapper.map(aliases)
      def strict = mapper.withMapping('duration', 'minutes').asStrict()
      aliases.title = 'unrelated'

      expect:
      mapper.apply('title') == 'label'
      mapper.apply('duration') == 'duration'
      strict.apply('duration') == 'minutes'

      when:
      strict.apply('other')

      then:
      thrown(IllegalArgumentException)
   }
}
