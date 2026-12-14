/*
 * Copyright (c) 2019. Ontario Institute for Cancer Research
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package bio.overture.song.server.security;

import static bio.overture.song.server.utils.Scopes.extractGrantedScopes;
import static bio.overture.song.server.utils.Scopes.extractGrantedScopesFromRpt;

import bio.overture.song.server.security.authz.AuthZAuthorizationService;
import bio.overture.song.server.security.authz.AuthZServiceTokenAuthentication;
import bio.overture.song.server.security.authz.AuthZUserTokenAuthentication;
import bio.overture.song.server.service.auth.KeycloakAuthorizationService;
import java.util.Set;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@Slf4j
@Builder
public class SystemSecurity {

  @NonNull private final String systemScope;
  private final String provider;

  @Autowired private KeycloakAuthorizationService keycloakAuthorizationService;
  @Autowired private AuthZAuthorizationService authZAuthorizationService;

  /**
   * Checks whether the request has system level access, for example to register schemas. The result
   * is logged at INFO level with the requester and reason.
   *
   * <p>With the pcglauthz provider, only an admin user, per {@link
   * AuthZAuthorizationService#checkAdmin}, is granted access. Services are always denied.
   */
  public boolean authorize(@NonNull Authentication authentication) {
    AccessDecision decision;
    if ("pcglauthz".equalsIgnoreCase(provider)) {

      if (authentication instanceof AuthZServiceTokenAuthentication) {
        // Verified service token. Services do not have system level access to modify schemas or
        // studies.
        decision = AccessDecision.deny("services do not have system access");
      } else if (authentication instanceof AuthZUserTokenAuthentication) {

        val claims = ((AuthZUserTokenAuthentication) authentication).getUserClaims();

        decision = authZAuthorizationService.checkAdmin(claims);
      } else {
        // Fallthrough case for if something unexpected happened and the Authentication object
        // does not match any of the expected types. Deny access to protected resource.
        decision =
            AccessDecision.deny(
                "unsupported authentication type " + authentication.getClass().getSimpleName());
      }
    } else {
      decision = checkSystemScopes(authentication);
    }

    log.info(
        "System access {} - {} reason={}",
        decision.isGranted() ? "granted" : "denied",
        Requester.describe(authentication),
        decision.getReason());
    return decision.isGranted();
  }

  /** Scope based system check used by the upstream Keycloak and Ego providers. */
  private AccessDecision checkSystemScopes(Authentication authentication) {
    Set<String> grantedScopes;

    if ("keycloak".equalsIgnoreCase(provider) && authentication instanceof JwtAuthenticationToken) {

      val authGrants =
          keycloakAuthorizationService.fetchAuthorizationGrants(
              ((JwtAuthenticationToken) authentication).getToken().getTokenValue());

      grantedScopes = extractGrantedScopesFromRpt(authGrants);
    } else {
      // extract scopes from authentication object
      grantedScopes = extractGrantedScopes(authentication);
    }

    if (verifyOneOfSystemScope(grantedScopes)) {
      return AccessDecision.grant("has system scope");
    }
    return AccessDecision.deny("missing system scope");
  }

  public boolean verifyOneOfSystemScope(@NonNull Set<String> grantedScopes) {
    return grantedScopes.stream().anyMatch(this::isGrantedForSystem);
  }

  public boolean isGrantedForSystem(@NonNull String tokenScope) {
    log.debug(
        "Checking if input scope '{}' is granted for system scope '{}'", tokenScope, systemScope);
    return systemScope.equals(tokenScope);
  }
}
