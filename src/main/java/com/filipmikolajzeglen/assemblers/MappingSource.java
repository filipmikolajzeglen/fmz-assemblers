package com.filipmikolajzeglen.assemblers;

import java.beans.Introspector;
import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;

/** Inspect metadata once during construction without calling source getters or reading field values. */
final class MappingSource
{
   private final Class<?> type;
   private final Set<String> fields = new TreeSet<>();

   MappingSource(Class<?> type)
   {
      this.type = type;
      for (Class<?> owner = type; owner != null && owner != Object.class; owner = owner.getSuperclass())
      {
         for (Field field : owner.getDeclaredFields())
         {
            int modifiers = field.getModifiers();
            if (!field.isSynthetic() && !Modifier.isStatic(modifiers) && !Modifier.isTransient(modifiers))
            {
               fields.add(field.getName());
            }
         }
      }
   }

   String property(StandardMapper.Getter<?, ?> getter)
   {
      try
      {
         var method = getter.getClass().getDeclaredMethod("writeReplace");
         if (!method.trySetAccessible() || !(method.invoke(getter) instanceof SerializedLambda lambda)
               || lambda.getCapturedArgCount() != 0
               || lambda.getImplMethodKind() == MethodHandleInfo.REF_invokeStatic)
         {
            throw new IllegalArgumentException("Expected a direct getter reference, or use from(name, reader)");
         }
         String name = lambda.getImplMethodName();
         if (fields.contains(name))
         {
            return name;
         }
         return Introspector.decapitalize(name.replaceFirst("^(get|is)(?=[A-Z])", ""));
      }
      catch (ReflectiveOperationException ex)
      {
         throw new IllegalArgumentException("Cannot inspect getter. Use from(name, reader) or fromUnhandled(reader)", ex);
      }
   }

   void verify(Set<String> selected, Set<String> used, Set<String> ignored)
   {
      if (!fields.containsAll(selected))
      {
         var unknown = new TreeSet<>(selected);
         unknown.removeAll(fields);
         throw new IllegalStateException(type.getName() + " unknown selected fields=" + unknown);
      }
      Coverage.verifyFields(type, selected.isEmpty() ? fields : selected, used, ignored);
   }
}
