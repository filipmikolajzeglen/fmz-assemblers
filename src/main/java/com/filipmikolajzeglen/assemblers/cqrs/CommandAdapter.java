package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.ExecutionContext;

/** Assemble a command, execute it once and map its non-null result. */
public record CommandAdapter<S, R, T>(Dispatcher dispatcher, Assembler<S, ? extends Command<R>> input,
      Assembler<R, T> output)
{
   public CommandAdapter
   {
      Objects.requireNonNull(dispatcher, "dispatcher");
      Objects.requireNonNull(input, "input");
      Objects.requireNonNull(output, "output");
   }

   public CommandAdapter<S, R, T> withContext(ExecutionContext context)
   {
      return new CommandAdapter<>(dispatcher.withContext(context), input, output);
   }

   public T execute(S source)
   {
      // Adapter mappings run outside dispatcher.execute and need the same metadata on both sides.
      return dispatcher.contexts().callWith(dispatcher.executionContext(), () -> executeInContext(source));
   }

   private T executeInContext(S source)
   {
      Command<R> command = Objects.requireNonNull(input.assemble(Objects.requireNonNull(source, "source")), "command");
      R result = Objects.requireNonNull(dispatcher.execute(command), "command result");
      return Objects.requireNonNull(output.assemble(result), "output");
   }
}
