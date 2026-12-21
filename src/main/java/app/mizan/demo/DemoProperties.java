package app.mizan.demo;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param enabled fill an empty database with the demo company when the server starts
 * @param rebuild wipe the database, build the demo company again and stop
 */
@ConfigurationProperties("mizan.demo")
record DemoProperties(boolean enabled, boolean rebuild) {}
