package bio.overture.song.server.security.authz;

import bio.overture.song.core.exceptions.ServerErrors;
import bio.overture.song.core.exceptions.SongError;
import java.io.IOException;
import java.util.Collections;
import java.util.Optional;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

@Slf4j
@Component
@Profile("pcglauthz")
public class AuthZAuthenticationFilter extends OncePerRequestFilter {

  /** Request header with the AuthZ service ID of a service calling this application. */
  public static final String SERVICE_ID_HEADER = "X-Service-Id";

  /** Request header with the token AuthZ issued to a service calling this application. */
  public static final String SERVICE_TOKEN_HEADER = "X-Service-Token";

  @Autowired private AuthZRestClient authZRestClient;

  @Override
  protected void doFilterInternal(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull FilterChain filterChain)
      throws ServletException, IOException {
    String serviceToken = request.getHeader(SERVICE_TOKEN_HEADER);
    String serviceId = request.getHeader(SERVICE_ID_HEADER);
    String authorizationHeader = request.getHeader("Authorization");

    boolean hasServiceToken = StringUtils.hasText(serviceToken);
    boolean hasServiceId = StringUtils.hasText(serviceId);

    if (hasServiceToken || hasServiceId) {
      // Any service header marks this as a request from another service. Service requests are
      // authenticated only by their service credentials and never fall back to the user Bearer
      // token.

      if (!(hasServiceToken && hasServiceId)) {
        logger.debug("Service token authentication failed - Missing service header");
        resolveError(
            request,
            response,
            ServerErrors.FORBIDDEN_TOKEN,
            "Both "
                + SERVICE_ID_HEADER
                + " and "
                + SERVICE_TOKEN_HEADER
                + " headers are required for service authentication");
        return;
      }

      val credentials = new AuthZServiceTokenCredentials(serviceId, serviceToken);

      boolean isVerified;
      try {
        isVerified = authZRestClient.verifyServiceToken(credentials);
      } catch (AuthZServiceVerificationException e) {
        logger.error("Service token authentication failed - Unable to verify with AuthZ", e);
        resolveError(
            request,
            response,
            ServerErrors.UNKNOWN_ERROR,
            "Unable to verify service token with the authorization service");
        return;
      }

      if (!isVerified) {
        logger.debug("Service token authentication failed - Invalid Service Token or Service ID");
        resolveError(
            request,
            response,
            ServerErrors.FORBIDDEN_TOKEN,
            "Service token is not valid for the requesting service");
        return;
      }

      // The authentication stored in the security context is the record that this request comes
      // from a verified service. Endpoint permission checks read it from there.
      SecurityContextHolder.getContext()
          .setAuthentication(
              new AuthZServiceTokenAuthentication(credentials, Collections.emptyList()));
      logger.debug("Service token authentication successful - Valid Service Token and Service ID");
    } else if (authorizationHeader != null) {
      // Request has an Authorization header.
      // Treat this request as coming from a user, check for a Bearer token to
      // authorize the
      // request.

      if (!authorizationHeader.startsWith("Bearer ")) {
        logger.debug("User token authentication failed - No Bearer token");
        resolveUnauthorized(response);
        return;
      }

      String bearerToken = authorizationHeader.substring(7);
      val userTokenAuthentication = getUserTokenAuthentication(bearerToken);
      if (userTokenAuthentication.isPresent()) {
        logger.debug("User token authentication successful - Valid User Token");
        SecurityContextHolder.getContext().setAuthentication(userTokenAuthentication.get());
      } else {
        logger.debug("User token authentication failed - Invalid User Token");
        resolveUnauthorized(response);
        return;
      }
    } else {
      // No auth information provided
      SecurityContextHolder.clearContext();
    }

    filterChain.doFilter(request, response);
  }

  private void resolveUnauthorized(@NonNull HttpServletResponse response) throws IOException {
    response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
  }

  /**
   * Ends the request with the status of the given error and a JSON body in the same format as other
   * Song error responses.
   */
  private void resolveError(
      @NonNull HttpServletRequest request,
      @NonNull HttpServletResponse response,
      @NonNull ServerErrors error,
      @NonNull String message)
      throws IOException {
    val songError =
        SongError.createSongError(error, message)
            .toBuilder()
            .requestUrl(request.getRequestURL().toString())
            .build();
    response.setStatus(error.getHttpStatus().value());
    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
    response.getWriter().write(songError.toJson());
  }

  private Optional<AuthZUserTokenAuthentication> getUserTokenAuthentication(
      String authorizationHeader) {
    try {
      Optional<AuthZUserClaims> verifyResponse =
          authZRestClient.verifyUserToken(authorizationHeader);
      if (verifyResponse.isPresent()) {
        val claims = verifyResponse.get();
        val authentication =
            new AuthZUserTokenAuthentication(authorizationHeader, claims, Collections.emptyList());
        return Optional.of(authentication);
      }
      return Optional.empty();
    } catch (Exception e) {
      // Verification failed, log but do not set authentication
      logger.error("Provided service token failed verification request.", e);
      return Optional.empty();
    }
  }

  @Override
  /**
   * Overriding this method to return 'false' to allow this auth filter to handle authentication
   * errors properly and return a 401 Unauthorized response instead of being bypassed to other
   * filters which could result in a 403 Forbidden response.
   */
  protected boolean shouldNotFilterErrorDispatch() {
    return false;
  }
}
