package app.mizan;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.modulith.Modulithic;

@SpringBootApplication
@ConfigurationPropertiesScan
@Modulithic(systemName = "Mizan", sharedModules = "shared")
public class MizanApplication {
  public static void main(String[] args) {
    var application = new SpringApplication(MizanApplication.class);
    application.setDefaultProperties(DatabaseUrl.toProperties(System.getenv("DATABASE_URL")));
    application.run(args);
  }
}
