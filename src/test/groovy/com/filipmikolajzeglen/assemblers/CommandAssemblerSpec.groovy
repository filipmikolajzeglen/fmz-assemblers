package com.filipmikolajzeglen.assemblers

import com.filipmikolajzeglen.assemblers.cqrs.CommandAssembler
import com.filipmikolajzeglen.assemblers.cqrs.VoidCommandAssembler
import com.filipmikolajzeglen.cqrs.core.*
import spock.lang.Specification

class CommandAssemblerSpec extends Specification {
   static class AddCommandDTO extends Command<String> {
      int value
   }

   static class SaveCommandDTO extends Command<Void> {}

   static class AddCommand extends AutonomousCommand<Integer> {
      int value

      @Override
      protected Integer execute(AutonomousCommandContext context) {
         return value + 1
      }
   }

   static record AddCommandAssembler(Assembler<Integer, String> resultAssembler)
         implements CommandAssembler<AddCommandDTO, Integer, String> {
      AddCommand assemble(AddCommandDTO dto) {
         return new AddCommand(value: dto.value)
      }
   }

   static class SaveCommandAssembler implements VoidCommandAssembler<SaveCommandDTO> {
      AddCommand assemble(SaveCommandDTO dto) {
         return new AddCommand(value: 10)
      }
   }

   private final List log = []

   private Dispatcher registry(CommandExecutor executor) {
      def trace = { cmd, next ->
         log << cmd.class.simpleName
         try {
            return next.invoke()
         } finally {
            log << '-' + cmd.class.simpleName
         }
      } as CommandInterceptor
      return new DispatcherDecorator(new DispatcherRegistry([executor], []), [trace], [])
   }

   def "execute the assembled command once and map its result before leaving the public command interceptor"() {
      given:
      def assembler = new AddCommandAssembler(Assembler.of { n -> log << 'map'; 'id-' + n })
      def dispatcher = registry(explicit ? OperationRegistration.command(AddCommandDTO, assembler) : assembler)

      expect:
      dispatcher.execute(new AddCommandDTO(value: 41)) == 'id-42'
      log == ['AddCommandDTO', 'AddCommand', '-AddCommand', 'map', '-AddCommandDTO']

      where:
      explicit << [false, true]
   }

   def "discard an internal result for a public command that returns void"() {
      expect:
      registry(new SaveCommandAssembler()).execute(new SaveCommandDTO()) == null
      log == ['SaveCommandDTO', 'AddCommand', '-AddCommand', '-SaveCommandDTO']
   }

   def "propagate failures from the result assembler to the outer command"() {
      given:
      def assembler = new AddCommandAssembler(Assembler.of { throw new IllegalStateException('conversion failed') })

      when:
      registry(assembler).execute(new AddCommandDTO())

      then:
      def ex = thrown(IllegalStateException)
      ex.message == 'conversion failed'
      log == ['AddCommandDTO', 'AddCommand', '-AddCommand', '-AddCommandDTO']
   }
}
