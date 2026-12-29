package com.filipmikolajzeglen.assemblers

import spock.lang.Specification

class AssemblerSpec extends Specification {

   static record Appointment(long id, String label, String note) {}
   static record AppointmentV2(long id, String label, String note, int revision) {}
   static record PublicSlot(String title) {}

   def "a second domain composes a public projection without leaking internal notes"() {
      given:
      Assembler<Appointment, String> label = Assembler.of { Appointment row -> row.label().trim() }
      def slot = label.andThen({ new PublicSlot(it) } as Assembler)
      def row = new Appointment(23L, ' Lunch ', 'private')
      def result = slot.list([row, row])

      expect:
      Assembler.identity().assemble(row).is(row)
      slot.optional(Optional.empty()).isEmpty()
      slot.optional(Optional.of(row)).get() == new PublicSlot('Lunch')
      result == [new PublicSlot('Lunch'), new PublicSlot('Lunch')]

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
}
