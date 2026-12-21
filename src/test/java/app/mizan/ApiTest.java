package app.mizan;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

/** The whole server on a real port with a real database. All tests share one, and one company. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(
    classes = MizanApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "mizan.auth.jwt-secret=only-for-the-tests-0123456789-0123456789",
      "mizan.auth.cookie-secure=true",
      // Enough for the tests that open twenty transactions at the same time.
      "spring.datasource.hikari.maximum-pool-size=24"
    })
@ContextConfiguration(initializers = TestDatabase.class)
@Import({TestCompany.class, Api.class})
@interface ApiTest {}
