package app.mizan.identity;

import app.mizan.shared.Actor;
import app.mizan.shared.Role;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableMethodSecurity
class SecurityConfiguration {
  /** OWASP's recommendation: 19 MB, two rounds, one lane. */
  @Bean
  PasswordEncoder passwordEncoder() {
    return new Argon2PasswordEncoder(16, 32, 1, 19_456, 2);
  }

  @Bean
  SecretKey jwtKey(MizanProperties properties) {
    String secret = properties.jwtSecret();
    if (secret == null || secret.isBlank()) {
      LoggerFactory.getLogger(getClass())
          .warn("MIZAN_JWT_SECRET is not set: everybody has to sign in again after a restart");
      byte[] random = new byte[32];
      new SecureRandom().nextBytes(random);
      return new SecretKeySpec(random, "HmacSHA256");
    }
    if (secret.length() < 32) {
      throw new IllegalStateException("MIZAN_JWT_SECRET needs at least 32 characters");
    }
    return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtEncoder jwtEncoder(SecretKey key) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(key));
  }

  @Bean
  JwtDecoder jwtDecoder(SecretKey key) {
    return NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
  }

  @Bean
  SecurityFilterChain security(HttpSecurity http) {
    AuthenticationEntryPoint signedOut =
        (request, response, e) -> {
          response.setStatus(401);
          response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
          response
              .getWriter()
              .write(
                  "{\"title\":\"Unauthorized\",\"status\":401,\"code\":\"signed_out\","
                      + "\"detail\":\"Please sign in.\"}");
        };
    return http
        // No session and no cookie carries any right except the refresh cookie, see AuthController.
        .csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(requests ->
            requests
                .requestMatchers(HttpMethod.POST, "/api/auth/*")
                .permitAll()
                .requestMatchers("/api/health", "/api/docs/**", "/api/openapi.json")
                .permitAll()
                .anyRequest()
                .authenticated())
        .oauth2ResourceServer(server ->
            server
                .jwt(jwt -> jwt.jwtAuthenticationConverter(SecurityConfiguration::authenticate))
                .authenticationEntryPoint(signedOut))
        .exceptionHandling(e -> e.authenticationEntryPoint(signedOut))
        .headers(headers ->
            headers
                .contentSecurityPolicy(csp ->
                    csp.policyDirectives(
                        "default-src 'self'; img-src 'self' data:; style-src 'self'"
                            + " 'unsafe-inline'; frame-ancestors 'none'"))
                .referrerPolicy(r ->
                    r.policy(
                        org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter
                            .ReferrerPolicy.NO_REFERRER)))
        .addFilterAfter(new ActorFilter(), AuthorizationFilter.class)
        .build();
  }

  private static JwtAuthenticationToken authenticate(Jwt jwt) {
    Role role = Role.valueOf(jwt.getClaimAsString("role"));
    List<GrantedAuthority> authorities = new ArrayList<>();
    for (var permission : role.permissions()) {
      authorities.add(new SimpleGrantedAuthority(permission.name()));
    }
    return new JwtAuthenticationToken(jwt, authorities);
  }

  /** From here on the request knows who is acting, see {@link Actor}. */
  static class ActorFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(
        HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
      if (SecurityContextHolder.getContext().getAuthentication()
          instanceof JwtAuthenticationToken token) {
        var actor =
            new Actor(
                Long.parseLong(token.getToken().getSubject()),
                Role.valueOf(token.getToken().getClaimAsString("role")));
        try {
          actor.call(() -> {
            chain.doFilter(request, response);
            return null;
          });
        } catch (ServletException | IOException | RuntimeException e) {
          throw e;
        } catch (Exception e) {
          throw new ServletException(e);
        }
      } else {
        chain.doFilter(request, response);
      }
    }
  }
}
