package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;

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

   public T execute(S source)
   {
      Command<R> command = Objects.requireNonNull(input.assemble(Objects.requireNonNull(source, "source")), "command");
      R result = Objects.requireNonNull(dispatcher.execute(command), "command result");
      return Objects.requireNonNull(output.assemble(result), "output");
   }
}
