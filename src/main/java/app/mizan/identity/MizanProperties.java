package app.mizan.identity;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param jwtSecret at least 32 characters; without one, a random secret lives as long as the
 *     process
 * @param cookieSecure off only for plain http during development
 */
@ConfigurationProperties("mizan.auth")
record MizanProperties(String jwtSecret, @DefaultValue("true") boolean cookieSecure) {}
