package app.mizan;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Hosting services give one DATABASE_URL (postgres://user:password@host/db); JDBC wants three. */
final class DatabaseUrl {
  private DatabaseUrl() {}

  static Map<String, Object> toProperties(String url) {
    Map<String, Object> properties = new HashMap<>();
    if (url == null || url.isBlank()) return properties;
    if (url.startsWith("jdbc:")) {
      properties.put("spring.datasource.url", url);
      return properties;
    }
    URI uri = URI.create(url);
    String port = uri.getPort() == -1 ? "" : ":" + uri.getPort();
    // libpq calls it channel_binding, the Java driver channelBinding.
    String query =
        uri.getRawQuery() == null
            ? ""
            : "?" + uri.getRawQuery().replace("channel_binding=", "channelBinding=");
    properties.put(
        "spring.datasource.url",
        "jdbc:postgresql://" + uri.getHost() + port + uri.getPath() + query);
    if (uri.getRawUserInfo() != null) {
      String[] login = uri.getRawUserInfo().split(":", 2);
      properties.put("spring.datasource.username", decode(login[0]));
      if (login.length > 1) properties.put("spring.datasource.password", decode(login[1]));
    }
    return properties;
  }

  private static String decode(String text) {
    return URLDecoder.decode(text.replace("+", "%2B"), StandardCharsets.UTF_8);
  }
}
