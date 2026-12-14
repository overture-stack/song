package bio.overture.song.server.security.authz;

import bio.overture.song.server.config.PCGLAuthZConfig;
import bio.overture.song.server.security.authz.dto.AuthZCreateServiceTokenRequest;
import bio.overture.song.server.security.authz.dto.AuthZCreateServiceTokenResponse;
import bio.overture.song.server.security.authz.dto.AuthZUserDetailsResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.Optional;
import lombok.extern.slf4j.Slf4j;
import lombok.val;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@Slf4j
@Component
@Profile("pcglauthz")
public class AuthZRestClient {
  @Autowired private PCGLAuthZConfig pcglAuthZConfig;

  private final RestTemplate restTemplate = new RestTemplate();

  private final ObjectMapper objectMapper = new ObjectMapper();

  private Optional<String> serviceVerificationToken = Optional.empty();

  private String sendPostCreateServiceToken() throws RestClientException {
    String url =
        UriComponentsBuilder.fromHttpUrl(pcglAuthZConfig.getHost())
            .pathSegment("service")
            .pathSegment(pcglAuthZConfig.getServiceId())
            .pathSegment("verify")
            .toUriString();

    HttpHeaders headers = new HttpHeaders();
    headers.set(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);

    HttpEntity<AuthZCreateServiceTokenRequest> request =
        new HttpEntity<>(
            new AuthZCreateServiceTokenRequest(pcglAuthZConfig.getServiceUUID()), headers);

    ResponseEntity<AuthZCreateServiceTokenResponse> response =
        restTemplate.exchange(url, HttpMethod.POST, request, AuthZCreateServiceTokenResponse.class);

    val body = response.getBody();

    log.debug("Create Service Token. Response code: {} - body: {}", response.getStatusCode(), body);

    if (body == null) {
      throw new RestClientException("Failed to retrieve Service Verification Token.");
    }

    return body.getToken();
  }

  /**
   * Makes a request to AuthZ to verify if a user Bearer token is valid, and if so retrieve the
   * user's auth claims.
   *
   * <p>This request requires that it is sent from a Service registered with AuthZ, so we send the
   * serviceVerificationToken as a header to authenticate this request. It can happen that this
   * token has expired, and in that case this request will receive an HTTP Error Response 403
   * FORBIDDEN. In this case, you can retrieve a new service token and retry the request.
   *
   * @return If successful, will return the User's auth claims.
   * @throws RestClientException
   */
  private AuthZUserClaims sendGetVerifyUserToken(String token) throws RestClientException {
    String url =
        UriComponentsBuilder.fromHttpUrl(pcglAuthZConfig.getHost()).path("/user/me").toUriString();

    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    headers.set("X-Service-Token", getServiceVerificationToken());
    headers.set("X-Service-Id", pcglAuthZConfig.getServiceId());

    HttpEntity<Void> request = new HttpEntity<>(headers);

    ResponseEntity<AuthZUserDetailsResponse> response =
        restTemplate.exchange(url, HttpMethod.GET, request, AuthZUserDetailsResponse.class);

    AuthZUserDetailsResponse userDetails = response.getBody();

    log.debug(
        "Verify User Token. Response code: {} - body: {}", response.getStatusCode(), userDetails);

    if (userDetails == null) {
      return null;
    }

    return userDetails.toClaims();
  }

  /**
   * Get the current service verification token, if present. If it is not present, a new token will
   * be fetched from AuthZ.
   *
   * @return
   * @throws RestClientException
   */
  public String getServiceVerificationToken() throws RestClientException {
    if (serviceVerificationToken.isPresent()) {
      return serviceVerificationToken.get();
    }
    serviceVerificationToken = Optional.of(sendPostCreateServiceToken());
    return serviceVerificationToken.get();
  }

  /**
   * Remove the stored Service Verification Token. This should be called when a request made using
   * this token is rejected as unauthorized from the receiving service, or if verifying a User Token
   * using the stored Service Token receives a 403 Forbidden response from AuthZ.
   *
   * @throws RestClientException
   */
  public void clearServiceVerificationToken() throws RestClientException {
    serviceVerificationToken = Optional.empty();
  }

  /**
   * Asks AuthZ whether a service token was issued to the given service ID. This is used to verify
   * the Service Token and ID headers received with an incoming request. Every call makes a new
   * request to AuthZ; results are not cached.
   *
   * <p>Returns:
   *
   * <ul>
   *   <li>true - AuthZ responded with a 2xx status and `{ "result": true }`
   *   <li>false - AuthZ responded with a 2xx status and `{ "result": false }`, or 403 because it
   *       does not know the service ID
   * </ul>
   *
   * @throws AuthZServiceVerificationException when AuthZ cannot be reached, responds with any other
   *     status, or responds without a boolean `result`. The status and response body are logged.
   */
  public boolean verifyServiceToken(AuthZServiceTokenCredentials credentials)
      throws AuthZServiceVerificationException {
    // The service ID comes from the incoming request, so it is encoded as a single path segment.
    // Passing a URI (not a String) to the RestTemplate prevents it from being encoded a second
    // time as a URI template.
    URI url =
        UriComponentsBuilder.fromHttpUrl(pcglAuthZConfig.getHost())
            .pathSegment("service", credentials.getServiceId(), "verify")
            .build()
            .encode()
            .toUri();

    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Service-Token", credentials.getServiceToken());

    HttpEntity<Void> request = new HttpEntity<>(headers);

    ResponseEntity<String> response;
    try {
      response = restTemplate.exchange(url, HttpMethod.GET, request, String.class);
    } catch (HttpClientErrorException.Forbidden e) {
      log.debug(
          "Verify Service Token. AuthZ does not recognize the service ID. Response code: {} - body: {}",
          e.getStatusCode(),
          e.getResponseBodyAsString());
      return false;
    } catch (HttpStatusCodeException e) {
      log.error(
          "Verify Service Token. Unexpected response from AuthZ. Response code: {} - body: {}",
          e.getStatusCode(),
          e.getResponseBodyAsString());
      throw new AuthZServiceVerificationException(
          "AuthZ responded to service token verification with status " + e.getStatusCode(), e);
    } catch (RestClientException e) {
      log.error("Verify Service Token. Request to AuthZ failed.", e);
      throw new AuthZServiceVerificationException(
          "Unable to complete service token verification request to AuthZ", e);
    }

    val body = response.getBody();

    log.debug("Verify Service Token. Response code: {} - body: {}", response.getStatusCode(), body);

    val result = readVerificationResult(body);
    if (!response.getStatusCode().is2xxSuccessful() || result.isEmpty()) {
      log.error(
          "Verify Service Token. Unexpected response from AuthZ. Response code: {} - body: {}",
          response.getStatusCode(),
          body);
      throw new AuthZServiceVerificationException(
          "AuthZ responded to service token verification with status "
              + response.getStatusCode()
              + " and no usable boolean result");
    }
    return result.get();
  }

  /**
   * Reads the `result` property from a service token verification response body.
   *
   * @return the value of `result` when the body is a JSON object with a boolean `result`, otherwise
   *     empty (including when the body is missing or is not valid JSON).
   */
  private Optional<Boolean> readVerificationResult(String body) {
    if (body == null) {
      return Optional.empty();
    }
    try {
      val result = objectMapper.readTree(body).get("result");
      if (result == null || !result.isBoolean()) {
        return Optional.empty();
      }
      return Optional.of(result.booleanValue());
    } catch (JsonProcessingException e) {
      return Optional.empty();
    }
  }

  /**
   * Checks user Bearer token with AuthZ to verify if the user is authenticated and retrieve their
   * Auth claims. This should be used to check Bearer tokens received with incoming requests.
   *
   * @param token
   * @return
   * @throws RestClientException
   */
  public Optional<AuthZUserClaims> verifyUserToken(String token) throws RestClientException {
    try {
      val response = sendGetVerifyUserToken(token);
      return Optional.ofNullable(response);

    } catch (HttpClientErrorException e) {
      if (e.getStatusCode() == HttpStatus.FORBIDDEN) {
        // Handle HTTP 403 Forbidden Response.
        // This response happens when the stored service token has expired, so we clear
        // it and try
        // one additional time
        clearServiceVerificationToken();
        val retryResponse = sendGetVerifyUserToken(token);
        return Optional.ofNullable(retryResponse);
      }
      return Optional.empty();
    }
  }
}
