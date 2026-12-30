package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.DelegatingCommandExecutor;

/** Assemble the public command C, execute its internal command, and map the result in the outer invocation. */
public interface CommandAssembler<C extends Command<O>, I, O> extends Assembler<C, Command<I>>, DelegatingCommandExecutor<C, O>
{
   Assembler<I, O> resultAssembler();

   @Override
   default O execute(AutonomousCommandContext context, C command)
   {
      Command<I> internal = Objects.requireNonNull(assemble(command), "internal command");
      if (command.getClass().isInstance(internal))
      {
         throw new IllegalArgumentException("Expected a distinct internal command for " + command.getClass().getName());
      }
      var result = Objects.requireNonNull(resultAssembler(), "result assembler");
      I value = Objects.requireNonNull(context.execute(internal), "command result");
      return Objects.requireNonNull(result.assemble(value), "assembled result");
   }
}
