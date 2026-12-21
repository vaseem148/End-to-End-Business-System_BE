package app.mizan.demo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Nobody works in a company that is half built. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class DemoGate extends OncePerRequestFilter {
  private final DemoState state;

  DemoGate(DemoState state) {
    this.state = state;
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (state.ready() || request.getRequestURI().equals("/api/health")) {
      chain.doFilter(request, response);
      return;
    }
    response.setStatus(503);
    response.setHeader("Retry-After", "5");
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response
        .getWriter()
        .write(
            "{\"title\":\"Service Unavailable\",\"status\":503,\"code\":\"demo_building\","
                + "\"detail\":\"The demo company is being built. Try again in a minute.\"}");
  }
}
