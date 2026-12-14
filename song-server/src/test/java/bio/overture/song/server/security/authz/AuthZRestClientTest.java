package bio.overture.song.server.security.authz;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bio.overture.song.server.config.PCGLAuthZConfig;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

public class AuthZRestClientTest {

  private static final String SERVICE_ID = "indexer";
  private static final String SERVICE_TOKEN = "service-token-value";
  private static final String VERIFY_PATH = "/service/indexer/verify";

  private WireMockServer wireMockServer;
  private PCGLAuthZConfig authZConfig;
  private AuthZRestClient authZRestClient;

  @BeforeEach
  public void beforeEach() {
    wireMockServer = new WireMockServer(options().dynamicPort());
    wireMockServer.start();

    authZConfig = new PCGLAuthZConfig();
    authZConfig.setHost("http://localhost:" + wireMockServer.port());
    authZConfig.setServiceId("song");
    authZConfig.setServiceUUID("00000000-0000-0000-0000-000000000000");

    authZRestClient = new AuthZRestClient();
    ReflectionTestUtils.setField(authZRestClient, "pcglAuthZConfig", authZConfig);
  }

  @AfterEach
  public void afterEach() {
    wireMockServer.stop();
  }

  private void stubVerifyResponse(String path, int status, String body) {
    wireMockServer.stubFor(
        get(urlEqualTo(path))
            .willReturn(
                aResponse()
                    .withStatus(status)
                    .withHeader("Content-Type", "application/json")
                    .withBody(body)));
  }

  private boolean verify(String serviceId) {
    return authZRestClient.verifyServiceToken(
        new AuthZServiceTokenCredentials(serviceId, SERVICE_TOKEN));
  }

  @Test
  public void verifyServiceToken_resultTrue_returnsTrue() {
    stubVerifyResponse(VERIFY_PATH, 200, "{\"result\": true}");

    assertThat(verify(SERVICE_ID)).isTrue();
    wireMockServer.verify(
        getRequestedFor(urlEqualTo(VERIFY_PATH))
            .withHeader("X-Service-Token", equalTo(SERVICE_TOKEN)));
  }

  @Test
  public void verifyServiceToken_resultFalse_returnsFalse() {
    stubVerifyResponse(VERIFY_PATH, 200, "{\"result\": false}");

    assertThat(verify(SERVICE_ID)).isFalse();
  }

  @Test
  public void verifyServiceToken_non200SuccessStatus_returnsResult() {
    stubVerifyResponse(VERIFY_PATH, 202, "{\"result\": true}");

    assertThat(verify(SERVICE_ID)).isTrue();
  }

  @Test
  public void verifyServiceToken_redirectStatus_throws() {
    stubVerifyResponse(VERIFY_PATH, 302, "{\"result\": true}");

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_forbidden_returnsFalse() {
    stubVerifyResponse(VERIFY_PATH, 403, "{\"error\": \"Service indexer does not exist\"}");

    assertThat(verify(SERVICE_ID)).isFalse();
  }

  @Test
  public void verifyServiceToken_serverError_throws() {
    stubVerifyResponse(VERIFY_PATH, 500, "{\"error\": \"internal\"}");

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_badRequest_throws() {
    stubVerifyResponse(VERIFY_PATH, 400, "{\"title\": \"Bad Request\"}");

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_missingResult_throws() {
    stubVerifyResponse(VERIFY_PATH, 200, "{}");

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_nonBooleanResult_throws() {
    stubVerifyResponse(VERIFY_PATH, 200, "{\"result\": \"true\"}");

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_nonJsonBody_throws() {
    stubVerifyResponse(VERIFY_PATH, 200, "not json");

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_authZUnreachable_throws() {
    wireMockServer.stop();

    assertThatThrownBy(() -> verify(SERVICE_ID))
        .isInstanceOf(AuthZServiceVerificationException.class);
  }

  @Test
  public void verifyServiceToken_serviceIdIsEncodedOnce() {
    stubVerifyResponse("/service/svc%20a%25b/verify", 200, "{\"result\": true}");

    assertThat(verify("svc a%b")).isTrue();
  }
}
