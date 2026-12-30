package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;

import com.filipmikolajzeglen.assemblers.Assembler;
import com.filipmikolajzeglen.cqrs.core.AutonomousCommandContext;
import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.DelegatingCommandExecutor;

/** Execute the internal command once and expose no result to the client. */
@FunctionalInterface
public interface VoidCommandAssembler<C extends Command<Void>> extends Assembler<C, Command<?>>, DelegatingCommandExecutor<C, Void>
{
   @Override
   default Void execute(AutonomousCommandContext context, C command)
   {
      Command<?> internal = Objects.requireNonNull(assemble(command), "internal command");
      if (command.getClass().isInstance(internal))
      {
         throw new IllegalArgumentException("Expected a distinct internal command for " + command.getClass().getName());
      }
      context.execute(internal);
      return null;
   }
}
