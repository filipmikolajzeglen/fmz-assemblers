package com.filipmikolajzeglen.assemblers.cqrs;

import java.lang.annotation.*;
import com.filipmikolajzeglen.cqrs.core.Operation;

/** Public entry point declared on its backend assembler, executor or performer. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ApiOperation
{
   String value();
   String[] groups() default {};
   String[] rest() default {};
   String[] grpc() default {};
   /** Optional backend name for grants. Never used to instantiate an operation. */
   Class<? extends Operation> target() default Operation.class;
}
