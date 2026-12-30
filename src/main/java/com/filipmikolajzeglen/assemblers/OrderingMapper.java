package com.filipmikolajzeglen.assemblers;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.UnaryOperator;

/** Immutable translation from public ordering keys to the corresponding internal properties. */
public final class OrderingMapper implements UnaryOperator<String>
{
   private final Map<String, String> properties;
   private final boolean strict;

   private OrderingMapper(Map<String, String> properties, boolean strict)
   {
      this.properties = Map.copyOf(properties);
      this.strict = strict;
   }

   /** Preserve names that have no explicit translation. */
   public static OrderingMapper empty()
   {
      return map(Map.of());
   }

   public static OrderingMapper map(Map<String, String> properties)
   {
      properties.forEach((key, value) -> {
         validate(key);
         validate(value);
      });
      return new OrderingMapper(properties, false);
   }

   public OrderingMapper withMapping(String external, String internal)
   {
      validate(external);
      validate(internal);
      var copy = new HashMap<>(properties);
      if (copy.putIfAbsent(external, internal) != null)
      {
         throw new IllegalArgumentException("Duplicate ordering key: " + external);
      }
      return new OrderingMapper(copy, strict);
   }

   /** Reject keys outside this view's declared sort properties before dispatching the internal query. */
   public OrderingMapper asStrict()
   {
      return new OrderingMapper(properties, true);
   }

   @Override
   public String apply(String property)
   {
      validate(property);
      String mapped = properties.get(property);
      if (mapped == null && strict)
      {
         throw new IllegalArgumentException("Unknown ordering key: " + property);
      }
      return mapped == null ? property : mapped;
   }

   private static void validate(String property)
   {
      if (Objects.requireNonNull(property, "property").isBlank())
      {
         throw new IllegalArgumentException("Expected a non-blank ordering key");
      }
   }
}
