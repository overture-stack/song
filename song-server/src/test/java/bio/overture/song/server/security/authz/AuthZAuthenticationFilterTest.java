package bio.overture.song.server.security.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import lombok.SneakyThrows;
import lombok.val;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

public class AuthZAuthenticationFilterTest {

  private static final String SERVICE_ID = "indexer";
  private static final String SERVICE_TOKEN = "service-token-value";
  private static final String BEARER_TOKEN = "user-token-value";

  private AuthZRestClient authZRestClient;
  private AuthZAuthenticationFilter filter;
  private MockHttpServletRequest request;
  private MockHttpServletResponse response;
  private MockFilterChain filterChain;

  @BeforeEach
  public void beforeEach() {
    authZRestClient = mock(AuthZRestClient.class);
    filter = new AuthZAuthenticationFilter();
    ReflectionTestUtils.setField(filter, "authZRestClient", authZRestClient);

    request = new MockHttpServletRequest("GET", "/studies/STUDY-1/analysis");
    response = new MockHttpServletResponse();
    filterChain = new MockFilterChain();
  }

  @AfterEach
  public void afterEach() {
    SecurityContextHolder.clearContext();
  }

  @SneakyThrows
  private void runFilter() {
    filter.doFilter(request, response, filterChain);
  }

  private boolean chainWasCalled() {
    return filterChain.getRequest() != null;
  }

  private static AuthZUserClaims userClaims() {
    return AuthZUserClaims.builder()
        .sub("user-1")
        .dataAdmin(false)
        .editableStudies(List.of())
        .readableStudies(List.of("STUDY-1"))
        .groups(List.of())
        .build();
  }

  @Test
  public void noServiceHeaders_usesBearerToken() {
    request.addHeader("Authorization", "Bearer " + BEARER_TOKEN);
    when(authZRestClient.verifyUserToken(BEARER_TOKEN)).thenReturn(Optional.of(userClaims()));

    runFilter();

    assertThat(chainWasCalled()).isTrue();
    assertThat(SecurityContextHolder.getContext().getAuthentication())
        .isInstanceOf(AuthZUserTokenAuthentication.class);
    verify(authZRestClient, never()).verifyServiceToken(any());
  }

  @Test
  @SneakyThrows
  public void onlyServiceIdHeader_forbidden() {
    request.addHeader(AuthZAuthenticationFilter.SERVICE_ID_HEADER, SERVICE_ID);
    request.addHeader("Authorization", "Bearer " + BEARER_TOKEN);

    runFilter();

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(response.getContentAsString()).contains("headers are required");
    assertThat(chainWasCalled()).isFalse();
    verify(authZRestClient, never()).verifyServiceToken(any());
    verify(authZRestClient, never()).verifyUserToken(anyString());
  }

  @Test
  public void onlyServiceTokenHeader_forbidden() {
    request.addHeader(AuthZAuthenticationFilter.SERVICE_TOKEN_HEADER, SERVICE_TOKEN);

    runFilter();

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(chainWasCalled()).isFalse();
  }

  @Test
  public void verifiedService_authenticatesAsServiceWithoutCheckingBearerToken() {
    request.addHeader(AuthZAuthenticationFilter.SERVICE_ID_HEADER, SERVICE_ID);
    request.addHeader(AuthZAuthenticationFilter.SERVICE_TOKEN_HEADER, SERVICE_TOKEN);
    request.addHeader("Authorization", "Bearer " + BEARER_TOKEN);
    when(authZRestClient.verifyServiceToken(
            new AuthZServiceTokenCredentials(SERVICE_ID, SERVICE_TOKEN)))
        .thenReturn(true);

    runFilter();

    assertThat(chainWasCalled()).isTrue();
    val authentication = SecurityContextHolder.getContext().getAuthentication();
    assertThat(authentication).isInstanceOf(AuthZServiceTokenAuthentication.class);
    assertThat(authentication.getPrincipal()).isEqualTo(SERVICE_ID);
    verify(authZRestClient, never()).verifyUserToken(anyString());
  }

  @Test
  @SneakyThrows
  public void unverifiedService_forbiddenWithoutBearerFallback() {
    request.addHeader(AuthZAuthenticationFilter.SERVICE_ID_HEADER, SERVICE_ID);
    request.addHeader(AuthZAuthenticationFilter.SERVICE_TOKEN_HEADER, SERVICE_TOKEN);
    request.addHeader("Authorization", "Bearer " + BEARER_TOKEN);
    when(authZRestClient.verifyServiceToken(any())).thenReturn(false);

    runFilter();

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(response.getContentAsString())
        .contains("Service token is not valid for the requesting service");
    assertThat(chainWasCalled()).isFalse();
    verify(authZRestClient, never()).verifyUserToken(anyString());
  }

  @Test
  public void authZVerificationError_internalServerError() {
    request.addHeader(AuthZAuthenticationFilter.SERVICE_ID_HEADER, SERVICE_ID);
    request.addHeader(AuthZAuthenticationFilter.SERVICE_TOKEN_HEADER, SERVICE_TOKEN);
    when(authZRestClient.verifyServiceToken(any()))
        .thenThrow(new AuthZServiceVerificationException("AuthZ unavailable"));

    runFilter();

    assertThat(response.getStatus()).isEqualTo(500);
    assertThat(chainWasCalled()).isFalse();
  }
}
