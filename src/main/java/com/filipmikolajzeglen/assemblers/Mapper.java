package com.filipmikolajzeglen.assemblers;

/** An assembler that can also populate an existing mutable target. */
public interface Mapper<S, T> extends Assembler<S, T>
{
   void fill(T target, S source);

   default T fillOrAssemble(T target, S source)
   {
      if (target == null)
      {
         return assemble(source);
      }
      fill(target, source);
      return target;
   }
}
