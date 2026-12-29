package com.filipmikolajzeglen.assemblers;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Test helper for record schemas. Checks declarations only, without inspecting mapping code. */
public final class Coverage
{
   private Coverage()
   {
   }

   public static void verify(Class<? extends Record> source, Set<String> used, Map<String, String> ignored)
   {
      if (!source.isRecord())
      {
         throw new IllegalArgumentException("Expected a record: " + source.getName());
      }
      var names = Arrays.stream(source.getRecordComponents())
            .map(RecordComponent::getName).collect(Collectors.toSet());
      var declared = new TreeSet<>(used);
      ignored.forEach((name, reason) -> {
         if (reason == null || reason.isBlank() || !declared.add(name))
         {
            throw new IllegalStateException("Invalid exclusion for " + source.getName() + "." + name);
         }
      });
      var missing = new TreeSet<>(names);
      missing.removeAll(declared);
      declared.removeAll(names);
      if (!missing.isEmpty() || !declared.isEmpty())
      {
         throw new IllegalStateException(source.getName() + " missing=" + missing + " stale=" + declared);
      }
   }
}
