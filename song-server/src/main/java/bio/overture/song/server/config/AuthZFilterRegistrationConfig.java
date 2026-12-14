package bio.overture.song.server.config;

import bio.overture.song.server.security.authz.AuthZAuthenticationFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("pcglauthz")
public class AuthZFilterRegistrationConfig {

  /**
   * Stops Spring Boot from registering the AuthZ filter in the servlet filter chain. Spring Boot
   * registers every Filter bean there by default, which would run the filter even when the `secure`
   * profile is inactive. The filter is instead added only to the Spring Security filter chain, so
   * user and service token checks run only when security is enabled.
   */
  @Bean
  public FilterRegistrationBean<AuthZAuthenticationFilter> authZAuthenticationFilterRegistration(
      AuthZAuthenticationFilter filter) {
    FilterRegistrationBean<AuthZAuthenticationFilter> registration =
        new FilterRegistrationBean<>(filter);
    registration.setEnabled(false);
    return registration;
  }
}
