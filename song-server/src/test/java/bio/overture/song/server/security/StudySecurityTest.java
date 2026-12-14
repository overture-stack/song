package bio.overture.song.server.security;

import static org.assertj.core.api.Assertions.assertThat;

import bio.overture.song.server.security.authz.AuthZAuthorizationService;
import bio.overture.song.server.security.authz.AuthZServiceTokenAuthentication;
import bio.overture.song.server.security.authz.AuthZServiceTokenCredentials;
import bio.overture.song.server.security.authz.AuthZUserClaims;
import bio.overture.song.server.security.authz.AuthZUserTokenAuthentication;
import java.util.Collections;
import java.util.List;
import lombok.val;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.Authentication;
import org.springframework.test.util.ReflectionTestUtils;

public class StudySecurityTest {

  private static final String STUDY_ID = "STUDY-1";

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

  private static Authentication serviceAuthentication() {
    return new AuthZServiceTokenAuthentication(
        new AuthZServiceTokenCredentials("indexer", "service-token-value"),
        Collections.emptyList());
  }

  private static Authentication userAuthentication(
      boolean dataAdmin, List<String> editableStudies, List<String> readableStudies) {
    val claims =
        AuthZUserClaims.builder()
            .sub("user-1")
            .dataAdmin(dataAdmin)
            .editableStudies(editableStudies)
            .readableStudies(readableStudies)
            .groups(List.of())
            .build();
    return new AuthZUserTokenAuthentication("user-token-value", claims, Collections.emptyList());
  }

  @Test
  public void service_canReadAnyStudy() {
    assertThat(studySecurity.authorizeRead(serviceAuthentication(), STUDY_ID)).isTrue();
    assertThat(studySecurity.authorizeRead(serviceAuthentication(), "OTHER-STUDY")).isTrue();
  }

  @Test
  public void service_cannotWrite() {
    assertThat(studySecurity.authorize(serviceAuthentication(), STUDY_ID)).isFalse();
  }

  @Test
  public void userWithReadableStudy_canReadButNotWrite() {
    val authentication = userAuthentication(false, List.of(), List.of(STUDY_ID));

    assertThat(studySecurity.authorizeRead(authentication, STUDY_ID)).isTrue();
    assertThat(studySecurity.authorize(authentication, STUDY_ID)).isFalse();
  }

  @Test
  public void userWithEditableStudy_canReadAndWrite() {
    val authentication = userAuthentication(false, List.of(STUDY_ID), List.of());

    assertThat(studySecurity.authorizeRead(authentication, STUDY_ID)).isTrue();
    assertThat(studySecurity.authorize(authentication, STUDY_ID)).isTrue();
  }

  @Test
  public void admin_canReadAndWrite() {
    val authentication = userAuthentication(true, List.of(), List.of());

    assertThat(studySecurity.authorizeRead(authentication, STUDY_ID)).isTrue();
    assertThat(studySecurity.authorize(authentication, STUDY_ID)).isTrue();
  }

  @Test
  public void userWithoutStudy_cannotReadOrWrite() {
    val authentication = userAuthentication(false, List.of("OTHER"), List.of("OTHER"));

    assertThat(studySecurity.authorizeRead(authentication, STUDY_ID)).isFalse();
    assertThat(studySecurity.authorize(authentication, STUDY_ID)).isFalse();
  }
}
