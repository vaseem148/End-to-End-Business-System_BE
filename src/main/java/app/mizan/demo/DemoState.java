package app.mizan.demo;

import org.springframework.stereotype.Component;

/** How far the building of the demo company is. Without a demo it is ready from the start. */
@Component
class DemoState {
  private volatile int percent = 100;

  int percent() {
    return percent;
  }

  boolean ready() {
    return percent >= 100;
  }

  void at(int value) {
    percent = value;
  }
}
