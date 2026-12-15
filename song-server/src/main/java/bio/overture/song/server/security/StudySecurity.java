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
import bio.overture.song.server.service.analysis.AnalysisService;
import bio.overture.song.server.service.auth.KeycloakAuthorizationService;
import java.util.Collection;
import java.util.Set;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@Slf4j
@Builder
public class StudySecurity {

  @NonNull private final String studyPrefix;
  @NonNull private final String studySuffix;
  @NonNull private final String systemScope;
  private final String provider;

  @Autowired private KeycloakAuthorizationService keycloakAuthorizationService;

  @Autowired private AuthZAuthorizationService authZAuthorizationService;

  @Autowired private AnalysisService analysisService;

  /**
   * Checks whether the request may read data in a study. The result is logged at INFO level with
   * the requester, study, and reason.
   *
   * <p>With the pcglauthz provider, access is granted to:
   *
   * <ul>
   *   <li>a verified service, for every study
   *   <li>a user who can read the study, per {@link AuthZAuthorizationService#checkReadStudy}
   * </ul>
   *
   * <p>Other providers use the same scope check as {@link #authorize}.
   */
  public boolean authorizeRead(
      @NonNull Authentication authentication, @NonNull final String studyId) {
    AccessDecision decision;
    if ("pcglauthz".equalsIgnoreCase(provider)) {

      if (authentication instanceof AuthZServiceTokenAuthentication) {
        // Verified service token. Services can read data from every study.
        decision = AccessDecision.grant("verified service");
      } else if (authentication instanceof AuthZUserTokenAuthentication) {

        val claims = ((AuthZUserTokenAuthentication) authentication).getUserClaims();

        decision = authZAuthorizationService.checkReadStudy(claims, studyId);
      } else {
        // Fallthrough case for if something unexpected happened and the Authentication object
        // does not match any of the expected types. Deny access to protected resource.
        decision = unsupportedAuthentication(authentication);
      }
    } else {
      decision = checkStudyScopes(authentication, studyId);
    }

    return logStudyAccess("read", studyId, authentication, decision);
  }

  /**
   * Checks whether the request may read data in every one of the given studies, using {@link
   * #authorizeRead} for each. Used when one request reads data from several studies, such as
   * exporting a list of analyses.
   *
   * <p>Returns true for an empty collection: there is no study data to protect.
   */
  public boolean authorizeReadAll(
      @NonNull Authentication authentication, @NonNull Collection<String> studyIds) {
    return studyIds.stream().distinct().allMatch(studyId -> authorizeRead(authentication, studyId));
  }

  /**
   * Checks whether the request may read every one of the given analyses, without loading them.
   * Access is checked with {@link #authorizeReadAll} against the studies the analyses belong to.
   *
   * <p>Ids that do not exist are ignored and never cause a denial. Returns true when none of the
   * ids exist.
   */
  public boolean authorizeReadAnalyses(
      @NonNull Authentication authentication, @NonNull Collection<String> analysisIds) {
    return authorizeReadAll(authentication, analysisService.getStudyIds(analysisIds));
  }

  /**
   * Checks whether the request may modify data in a study. The result is logged at INFO level with
   * the requester, study, and reason.
   *
   * <p>With the pcglauthz provider, only a user who can edit the study, per {@link
   * AuthZAuthorizationService#checkEditStudy}, is granted access. Services are always denied.
   */
  public boolean authorize(@NonNull Authentication authentication, @NonNull final String studyId) {
    AccessDecision decision;
    if ("pcglauthz".equalsIgnoreCase(provider)) {

      if (authentication instanceof AuthZServiceTokenAuthentication) {
        // Verified service token. Services have read-only access and cannot modify study data.
        decision = AccessDecision.deny("services have read-only access");
      } else if (authentication instanceof AuthZUserTokenAuthentication) {

        val claims = ((AuthZUserTokenAuthentication) authentication).getUserClaims();

        decision = authZAuthorizationService.checkEditStudy(claims, studyId);
      } else {
        // Fallthrough case for if something unexpected happened and the Authentication object
        // does not match any of the expected types. Deny access to protected resource.
        decision = unsupportedAuthentication(authentication);
      }
    } else {
      decision = checkStudyScopes(authentication, studyId);
    }

    return logStudyAccess("write", studyId, authentication, decision);
  }

  /**
   * Checks whether the requester may see restricted analysis fields in a study. The result is
   * logged at DEBUG level with the requester, study, and reason.
   *
   * <p>With the pcglauthz provider, this is true for:
   *
   * <ul>
   *   <li>a verified service
   *   <li>a user for whom {@link AuthZAuthorizationService#checkEditStudy} grants the study
   * </ul>
   *
   * <p>It is false for any other authentication type. With any other provider, it is always true.
   */
  public boolean canViewRestrictedAnalysisFields(
      @NonNull Authentication authentication, @NonNull final String studyId) {
    if (!"pcglauthz".equalsIgnoreCase(provider)) {
      return true;
    }

    AccessDecision decision;
    if (authentication instanceof AuthZServiceTokenAuthentication) {
      decision = AccessDecision.grant("verified service");
    } else if (authentication instanceof AuthZUserTokenAuthentication) {
      val claims = ((AuthZUserTokenAuthentication) authentication).getUserClaims();
      decision = authZAuthorizationService.checkEditStudy(claims, studyId);
    } else {
      decision = unsupportedAuthentication(authentication);
    }

    return decision.isGranted();
  }

  /**
   * Checks whether the requester may see restricted analysis fields in every study, without naming
   * one. Nothing is logged.
   *
   * <p>With the pcglauthz provider, this is true for a verified service or a user whose claims mark
   * them as a data admin, and false otherwise. With any other provider, it is always true.
   */
  public boolean canViewRestrictedAnalysisFieldsInAllStudies(Authentication authentication) {
    if (!"pcglauthz".equalsIgnoreCase(provider)) {
      return true;
    }
    if (authentication instanceof AuthZServiceTokenAuthentication) {
      return true;
    }
    return authentication instanceof AuthZUserTokenAuthentication
        && ((AuthZUserTokenAuthentication) authentication).getUserClaims().isDataAdmin();
  }

  private static AccessDecision unsupportedAuthentication(Authentication authentication) {
    return AccessDecision.deny(
        "unsupported authentication type " + authentication.getClass().getSimpleName());
  }

  /** Logs the outcome of a study access check and returns whether access was granted. */
  private static boolean logStudyAccess(
      String accessType, String studyId, Authentication authentication, AccessDecision decision) {
    log.info(
        "Study {} access {} - studyId={} {} reason={}",
        accessType,
        decision.isGranted() ? "granted" : "denied",
        studyId,
        Requester.describe(authentication),
        decision.getReason());
    return decision.isGranted();
  }

  /** Scope based study check used by the upstream Keycloak and Ego providers. */
  private AccessDecision checkStudyScopes(Authentication authentication, String studyId) {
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

    if (verifyOneOfStudyScope(grantedScopes, studyId)) {
      return AccessDecision.grant("has study or system scope");
    }
    return AccessDecision.deny("missing study or system scope");
  }

  public boolean isGrantedForStudy(@NonNull String tokenScope, @NonNull String studyId) {
    log.info(
        "Checking if input scope '{}' is granted for study scope '{}'",
        tokenScope,
        getStudyScope(studyId));
    return systemScope.equals(tokenScope)
        || isScopeMatchStudy(tokenScope, studyId); // short-circuit
  }

  public boolean verifyOneOfStudyScope(
      @NonNull Set<String> grantedScopes, @NonNull final String studyId) {
    return grantedScopes.stream().anyMatch(s -> isGrantedForStudy(s, studyId));
  }

  public boolean isScopeMatchStudy(@NonNull String tokenScope, @NonNull String studyId) {
    return getStudyScope(studyId).equals(tokenScope);
  }

  public String getStudyScope(@NonNull String studyId) {
    return studyPrefix + studyId + studySuffix;
  }
}
