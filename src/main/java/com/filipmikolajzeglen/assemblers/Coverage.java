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
      ignored.forEach((name, reason) -> {
         if (reason == null || reason.isBlank())
         {
            throw new IllegalStateException("Invalid exclusion for " + source.getName() + "." + name);
         }
      });
      verifyFields(source, names, used, ignored.keySet());
   }

   static void verifyFields(Class<?> type, Set<String> fields, Set<String> used, Set<String> ignored)
   {
      var overlap = new TreeSet<>(used);
      overlap.retainAll(ignored);
      var declared = new TreeSet<>(used);
      declared.addAll(ignored);
      var missing = new TreeSet<>(fields);
      missing.removeAll(declared);
      declared.removeAll(fields);
      if (!missing.isEmpty() || !declared.isEmpty() || !overlap.isEmpty())
      {
         throw new IllegalStateException(type.getName() + " missing=" + missing + " stale=" + declared
               + " usedAndIgnored=" + overlap);
      }
   }
}
