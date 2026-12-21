package app.mizan;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModulesTest {
  /** No module reaches into another one, and no two modules need each other. */
  @Test
  void modulesKeepTheirBorders() {
    ApplicationModules.of(MizanApplication.class).verify();
  }
}
