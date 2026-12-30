package com.filipmikolajzeglen.assemblers

import com.filipmikolajzeglen.values.Choice
import com.filipmikolajzeglen.values.Input
import spock.lang.Specification

class AssemblerSpec extends Specification {

   static record Appointment(long id, String label, String note) {}
   static record AppointmentV2(long id, String label, String note, int revision) {}
   static record PublicAppointment(String title) {}

   def "a second domain composes a public projection without leaking internal notes"() {
      given:
      Assembler<Appointment, String> label = Assembler.of { Appointment row -> row.label().trim() }
      def view = label.andThen({ new PublicAppointment(it) } as Assembler)
      def row = new Appointment(23L, ' Lunch ', 'private')
      def result = view.list([row, row])

      expect:
      Assembler.identity().assemble(row).is(row)
      view.optional(Optional.empty()).isEmpty()
      view.optional(Optional.of(row)).get() == new PublicAppointment('Lunch')
      result == [new PublicAppointment('Lunch'), new PublicAppointment('Lunch')]

      when:
      result.clear()

      then:
      thrown(UnsupportedOperationException)
   }

   def "reject null inputs and results instead of silently dropping a row"() {
      when:
      operation.call()

      then:
      thrown(NullPointerException)

      where:
      operation << [
            { Assembler.of { null }.input(Input.of('x')) },
            { Assembler.of { null }.choice(Choice.of('x')) },
            { Assembler.of { 'x' }.assemble(null) },
            { Assembler.of { null }.assemble('x') },
            { Assembler.identity().list([null]) },
            { ({ null } as Assembler).optional(Optional.of('x')) },
            { ({ null } as Assembler).andThen(Assembler.identity()).assemble('x') }
      ]
   }

   def "coverage detects record changes and reports missing and obsolete names"() {
      given:
      def ignored = [note: 'internal only']
      Coverage.verify(Appointment, ['id', 'label'] as Set, ignored)

      when:
      Coverage.verify(AppointmentV2, ['id', 'label', 'legacy'] as Set, ignored)

      then:
      def error = thrown(IllegalStateException)
      error.message.contains('missing=[revision]')
      error.message.contains('stale=[legacy]')
   }

   def "an exclusion needs a reason and cannot overlap a used field"() {
      when:
      Coverage.verify(Appointment, ['id', 'label'] as Set, ignored)

      then:
      thrown(IllegalStateException)

      where:
      ignored << [[note: '  '], [note: null], [id: 'also ignored', note: 'private']]
   }

   def "a fluent mapping preserves omission, default and null and converts concrete inputs"() {
      given:
      def calls = []
      def mapper = MappingExample.options(Assembler.of { String value -> calls.add(value); value.strip() })

      when:
      def result = mapper.assemble(new MappingExample.Options(label, caption))

      then:
      result.label == expectedLabel
      result.caption == expectedCaption
      calls == expectedCalls

      where:
      label           | caption             | expectedLabel   | expectedCaption     | expectedCalls
      Input.omitted() | Choice.useDefault() | Input.omitted() | Choice.useDefault() | []
      Input.of(null)  | Choice.of(null)     | Input.of(null)  | Choice.of(null)     | []
      Input.of(' a ') | Choice.of(' b ')    | Input.of('a')   | Choice.of('b')      | [' a ', ' b ']
   }
}
