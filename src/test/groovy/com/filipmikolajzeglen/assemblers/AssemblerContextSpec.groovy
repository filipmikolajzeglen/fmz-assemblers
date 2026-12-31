package com.filipmikolajzeglen.assemblers

import com.filipmikolajzeglen.assemblers.cqrs.CommandAdapter
import com.filipmikolajzeglen.assemblers.cqrs.CommandAssembler
import com.filipmikolajzeglen.assemblers.cqrs.QueryAssembler
import com.filipmikolajzeglen.cqrs.core.*
import spock.lang.Specification

class AssemblerContextSpec extends Specification {
   static final ContextKey<String> LABEL = ContextKey.of('label', String)
   static class ReadQueryDTO extends Query<String> {}
   static class WriteCommandDTO extends Command<String> {}

   static class ReadQuery extends AutonomousQuery<Integer> {
      protected <R> R perform(AutonomousQueryContext context, ResultStrategy<Integer, R> strategy) {
         return strategy.expandSingle(context.require(LABEL).length())
      }
   }

   static class WriteCommand extends AutonomousCommand<Integer> {
      protected Integer execute(AutonomousCommandContext context) {
         return context.perform(new ReadQuery(), ResultStrategy.single())
      }
   }

   static record WriteCommandAssembler(ExecutionContextProvider provider, Assembler<Integer, String> resultAssembler)
         implements CommandAssembler<WriteCommandDTO, Integer, String> {
      WriteCommand assemble(WriteCommandDTO dto) {
         assert provider.current().require(LABEL) == 'write'
         new WriteCommand()
      }
   }

   static record ReadQueryAssembler(ExecutionContextProvider provider, Assembler<Integer, String> resultAssembler)
         implements QueryAssembler<ReadQueryDTO, Integer, String> {
      ReadQuery assemble(ReadQueryDTO dto) {
         assert provider.current().require(LABEL) == 'read'
         new ReadQuery()
      }
   }

   def provider = new ExecutionContextProvider()
   def output = Assembler.of { value -> provider.current().require(LABEL) + '/' + value }
   def dispatcher = new DispatcherRegistry([new WriteCommandAssembler(provider, output)],
         [new ReadQueryAssembler(provider, output)], { it.class }, provider)

   def 'command and query DTOs, nested operations and their result assemblers see the same scope'() {
      expect:
      dispatcher.withContext(ExecutionContext.empty().with(LABEL, 'write')).execute(new WriteCommandDTO()) == 'write/5'
      dispatcher.withContext(ExecutionContext.empty().with(LABEL, 'read')).perform(new ReadQueryDTO(), ResultStrategy.single()) == 'read/4'
      provider.current().find(LABEL).empty
   }

   def 'the adapter scopes the input and result even though both are outside execute'() {
      given:
      def request = ExecutionContext.empty().with(LABEL, 'adapter')
      def input = Assembler.of { source ->
         assert provider.current().require(LABEL) == source
         new WriteCommand()
      }
      def adapter = new CommandAdapter(dispatcher, input, output)

      expect:
      adapter.withContext(request).execute('adapter') == 'adapter/7'
      new CommandAdapter(dispatcher.withContext(request), input, output).execute('adapter') == 'adapter/7'
      provider.current().find(LABEL).empty
   }

   def 'an adapter mapping failure restores the enclosing scope on #stage'() {
      given:
      def input = Assembler.of { source ->
         if (stage == 'input') throw new IllegalStateException(stage)
         new WriteCommand()
      }
      def result = Assembler.of { throw new IllegalStateException(stage) }
      def adapter = new CommandAdapter(dispatcher, input, result)

      when:
      provider.runWith(ExecutionContext.empty().with(LABEL, 'outer')) {
         try {
            adapter.withContext(ExecutionContext.empty().with(LABEL, 'inner')).execute('request')
         } finally {
            assert provider.current().require(LABEL) == 'outer'
         }
      }

      then:
      def error = thrown(IllegalStateException)
      error.message == stage
      provider.current().find(LABEL).empty

      where:
      stage << ['input', 'output']
   }
}
