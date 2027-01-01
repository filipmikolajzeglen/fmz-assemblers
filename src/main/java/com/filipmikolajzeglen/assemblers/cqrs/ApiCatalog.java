package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.filipmikolajzeglen.cqrs.core.*;

/** Exact public DTO bindings. The same operation may have several distinct transport routes. */
public final class ApiCatalog
{
   private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]*(?:\\.[a-z][a-z0-9-]*)+");
   private final Map<Class<?>, Method> entries;

   public record Method(Class<? extends Operation> type, String id, Class<? extends Operation> target,
         Set<String> groups, Set<ApiRoute> routes)
   {
      public Method
      {
         groups = Set.copyOf(groups);
         routes = routes.isEmpty() ? Set.of(ApiRoute.direct()) : Set.copyOf(routes);
         boolean command = Command.class.isAssignableFrom(type);
         if ((!command && !Query.class.isAssignableFrom(type)) ||
               !(command ? Command.class : Query.class).isAssignableFrom(target)
               || !NAME.matcher(id).matches() || groups.stream().anyMatch(group -> !NAME.matcher(group).matches()))
         {
            throw new IllegalArgumentException("Invalid API declaration for " + type.getName());
         }
      }
   }

   private ApiCatalog(Collection<Method> methods)
   {
      Map<Class<?>, Method> types = new HashMap<>();
      Set<String> ids = new HashSet<>();
      Set<ApiRoute> routes = new HashSet<>();
      for (var method : methods)
      {
         if (types.putIfAbsent(method.type(), method) != null || !ids.add(method.id()))
         {
            throw new IllegalArgumentException("Duplicate API operation " + method.id());
         }
         for (var route : method.routes())
         {
            if (route.transport() != ApiRoute.Transport.DIRECT && !routes.add(route))
            {
               throw new IllegalArgumentException("Ambiguous route " + route);
            }
         }
      }
      entries = Map.copyOf(types);
   }

   public Collection<Method> methods() { return entries.values(); }
   public Optional<Method> find(Class<?> type) { return Optional.ofNullable(entries.get(type)); }
   public static Builder builder() { return new Builder(); }

   public static final class Builder
   {
      private final List<Method> declarations = new ArrayList<>();
      private final List<Binding> explicit = new ArrayList<>();

      public Builder discover(Iterable<?> beans, Function<Object, Class<?>> targetClass)
      {
         for (Object bean : beans)
         {
            Class<?> type = targetClass.apply(bean);
            while (type != null && !type.isAnnotationPresent(ApiOperation.class))
            {
               type = type.getSuperclass();
            }
            if (type != null)
            {
               var metadata = type.getDeclaredAnnotation(ApiOperation.class);
               var dto = OperationRegistration.operationType(type);
               var binding = new Binding(dto, metadata.value());
               binding.groups(metadata.groups()).rest(metadata.rest()).grpc(metadata.grpc());
               if (metadata.target() != Operation.class) binding.target(metadata.target());
               declarations.add(binding.freeze());
            }
         }
         return this;
      }

      public Builder operation(Class<? extends Operation> dto, String id, java.util.function.Consumer<Binding> config)
      {
         var binding = new Binding(dto, id);
         config.accept(binding);
         explicit.add(binding);
         return this;
      }

      public ApiCatalog build()
      {
         var methods = new ArrayList<>(declarations);
         explicit.forEach(item -> methods.add(item.freeze()));
         return new ApiCatalog(methods);
      }
   }

   public static final class Binding
   {
      private final Class<? extends Operation> type;
      private final String id;
      private Class<? extends Operation> target;
      private final Set<String> groups = new HashSet<>();
      private final Set<ApiRoute> routes = new HashSet<>();

      private Binding(Class<? extends Operation> type, String id)
      {
         this.type = this.target = Objects.requireNonNull(type);
         this.id = Objects.requireNonNull(id);
      }

      public Binding target(Class<? extends Operation> value)
      {
         target = Objects.requireNonNull(value);
         return this;
      }

      public Binding groups(String... values)
      {
         for (var value : values)
            if (!groups.add(value)) throw new IllegalArgumentException("Repeated group " + value);
         return this;
      }

      public Binding rest(String... routes) { return add(routes, ApiRoute::rest); }
      public Binding grpc(String... routes) { return add(routes, ApiRoute::grpc); }

      private Binding add(String[] paths, Function<String, ApiRoute> parse)
      {
         for (var path : paths)
            if (!routes.add(parse.apply(path))) throw new IllegalArgumentException("Repeated route " + path);
         return this;
      }

      private Method freeze() { return new Method(type, id, target, groups, routes); }
   }
}
