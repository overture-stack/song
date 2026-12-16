package bio.overture.song.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import bio.overture.song.core.model.ExportedPayload;
import bio.overture.song.server.security.authz.AuthZAuthorizationService;
import bio.overture.song.server.security.authz.AuthZServiceTokenAuthentication;
import bio.overture.song.server.security.authz.AuthZServiceTokenCredentials;
import bio.overture.song.server.security.authz.AuthZUserClaims;
import bio.overture.song.server.security.authz.AuthZUserTokenAuthentication;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

public class RestrictedAnalysisFieldsAdviceTest {

  private static final String STUDY_ID = "STUDY-1";

  private static final Map<String, Object> ANALYSIS =
      Map.of(
          "studyId",
          STUDY_ID,
          "analysisId",
          "A1",
          "experiment",
          Map.of("submitter_experiment_ids", List.of("EXP-1"), "platform", "ILLUMINA"));

  private StudySecurity studySecurity;

  @BeforeEach
  public void beforeEach() {
    studySecurity =
        StudySecurity.builder()
            .studyPrefix("STUDY.")
            .studySuffix(".WRITE")
            .systemScope("song.WRITE")
            .provider("pcglauthz")
            .build();
    ReflectionTestUtils.setField(
        studySecurity, "authZAuthorizationService", new AuthZAuthorizationService());
  }

  @AfterEach
  public void afterEach() {
    SecurityContextHolder.clearContext();
  }

  @SuppressWarnings("unchecked")
  private static RestrictedAnalysisFieldsAdvice advice(StudySecurity studySecurity) {
    return advice(studySecurity, new ObjectMapper());
  }

  @SuppressWarnings("unchecked")
  private static RestrictedAnalysisFieldsAdvice advice(
      StudySecurity studySecurity, ObjectMapper objectMapper) {
    ObjectProvider<StudySecurity> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(studySecurity);
    return new RestrictedAnalysisFieldsAdvice(objectMapper, provider);
  }

  private static Object write(RestrictedAnalysisFieldsAdvice advice, Object body) {
    return advice.beforeBodyWrite(
        body, null, null, MappingJackson2HttpMessageConverter.class, null, null);
  }

  private static Authentication user(List<String> editable, List<String> readable) {
    AuthZUserClaims claims =
        AuthZUserClaims.builder()
            .sub("user-1")
            .dataAdmin(false)
            .editableStudies(editable)
            .readableStudies(readable)
            .groups(List.of())
            .build();
    return new AuthZUserTokenAuthentication("user-token-value", claims, Collections.emptyList());
  }

  private static Authentication dataAdmin() {
    AuthZUserClaims claims =
        AuthZUserClaims.builder()
            .sub("admin-1")
            .dataAdmin(true)
            .editableStudies(List.of())
            .readableStudies(List.of())
            .groups(List.of())
            .build();
    return new AuthZUserTokenAuthentication("admin-token-value", claims, Collections.emptyList());
  }

  @Test
  public void readOnlyUser_fieldHidden() {
    SecurityContextHolder.getContext().setAuthentication(user(List.of(), List.of(STUDY_ID)));

    Object result = write(advice(studySecurity), List.of(ANALYSIS));

    assertThat(result).isInstanceOf(JsonNode.class);
    JsonNode analysis = ((JsonNode) result).get(0);
    assertThat(analysis.at("/experiment/submitter_experiment_ids").isMissingNode()).isTrue();
    assertThat(analysis.at("/experiment/platform").asText()).isEqualTo("ILLUMINA");
    assertThat(analysis.get("analysisId").asText()).isEqualTo("A1");
  }

  @Test
  public void editor_bodyUnchanged() {
    SecurityContextHolder.getContext().setAuthentication(user(List.of(STUDY_ID), List.of()));
    List<Map<String, Object>> body = List.of(ANALYSIS);

    assertThat(write(advice(studySecurity), body)).isSameAs(body);
  }

  @Test
  public void service_bodyUnchanged() {
    SecurityContextHolder.getContext()
        .setAuthentication(
            new AuthZServiceTokenAuthentication(
                new AuthZServiceTokenCredentials("indexer", "service-token-value"),
                Collections.emptyList()));
    List<Map<String, Object>> body = List.of(ANALYSIS);

    assertThat(write(advice(studySecurity), body)).isSameAs(body);
  }

  @Test
  public void serviceAndDataAdmin_bodyNotConverted() {
    ObjectMapper objectMapper = spy(new ObjectMapper());
    RestrictedAnalysisFieldsAdvice advice = advice(studySecurity, objectMapper);
    List<Map<String, Object>> body = List.of(ANALYSIS);

    SecurityContextHolder.getContext()
        .setAuthentication(
            new AuthZServiceTokenAuthentication(
                new AuthZServiceTokenCredentials("indexer", "service-token-value"),
                Collections.emptyList()));
    assertThat(write(advice, body)).isSameAs(body);

    SecurityContextHolder.getContext().setAuthentication(dataAdmin());
    assertThat(write(advice, body)).isSameAs(body);

    verify(objectMapper, never()).valueToTree(any());
  }

  @Test
  public void exportedPayload_readOnlyUser_fieldHidden() {
    SecurityContextHolder.getContext().setAuthentication(user(List.of(), List.of(STUDY_ID)));
    ExportedPayload payload =
        ExportedPayload.createExportedPayload(
            STUDY_ID,
            List.of(
                new ObjectMapper()
                    .valueToTree(
                        Map.of(
                            "experiment", Map.of("submitter_experiment_ids", List.of("EXP-1"))))));

    Object result = write(advice(studySecurity), List.of(payload));

    assertThat(
            ((JsonNode) result)
                .at("/0/payloads/0/experiment/submitter_experiment_ids")
                .isMissingNode())
        .isTrue();
  }

  @Test
  public void noAuthentication_fieldHidden() {
    Object result = write(advice(studySecurity), ANALYSIS);

    assertThat(((JsonNode) result).at("/experiment/submitter_experiment_ids").isMissingNode())
        .isTrue();
  }

  @Test
  public void securityDisabled_bodyUnchanged() {
    Map<String, Object> body = ANALYSIS;

    assertThat(write(advice(null), body)).isSameAs(body);
  }
}
