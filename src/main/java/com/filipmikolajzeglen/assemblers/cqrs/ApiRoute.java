package com.filipmikolajzeglen.assemblers.cqrs;

import java.util.Objects;
import java.util.regex.Pattern;

/** Use a route template from the server router, never a path or selector supplied by the caller. */
public record ApiRoute(Transport transport, String path)
{
   public enum Transport { REST, GRPC, DIRECT }

   private static final Pattern REST = Pattern.compile(
         "[A-Z]+ /(?:(?:[A-Za-z0-9._~-]+|\\{[a-zA-Z_][a-zA-Z0-9_]*})(?:/(?:[A-Za-z0-9._~-]+|\\{[a-zA-Z_][a-zA-Z0-9_]*}))*)?");
   private static final Pattern RPC = Pattern.compile("/[a-zA-Z_][a-zA-Z0-9_]*(?:\\.[a-zA-Z_][a-zA-Z0-9_]*)*/[a-zA-Z_][a-zA-Z0-9_]*");

   public ApiRoute
   {
      Objects.requireNonNull(path);
      boolean valid = switch (transport)
      {
         case REST -> REST.matcher(path).matches() && !path.matches(".*/\\.{1,2}(/.*)?");
         case GRPC -> RPC.matcher(path).matches();
         case DIRECT -> path.isEmpty();
      };
      if (!valid)
      {
         throw new IllegalArgumentException("Invalid route for " + transport);
      }
   }

   public static ApiRoute rest(String methodAndTemplate) { return new ApiRoute(Transport.REST, methodAndTemplate); }
   public static ApiRoute rest(String method, String template) { return rest(method + " " + template); }
   public static ApiRoute grpc(String path) { return new ApiRoute(Transport.GRPC, path); }
   public static ApiRoute direct() { return new ApiRoute(Transport.DIRECT, ""); }
}
