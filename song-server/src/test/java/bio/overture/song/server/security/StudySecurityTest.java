package bio.overture.song.server.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import bio.overture.song.server.security.authz.AuthZAuthorizationService;
import bio.overture.song.server.security.authz.AuthZServiceTokenAuthentication;
import bio.overture.song.server.security.authz.AuthZServiceTokenCredentials;
import bio.overture.song.server.security.authz.AuthZUserClaims;
import bio.overture.song.server.security.authz.AuthZUserTokenAuthentication;
import bio.overture.song.server.service.analysis.AnalysisService;
import java.util.Collections;
import java.util.List;
import java.util.Set;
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
  public void authorizeReadAll_grantsWhenUserCanReadEveryStudy() {
    val authentication = userAuthentication(false, List.of("OTHER"), List.of(STUDY_ID));

    assertThat(studySecurity.authorizeReadAll(authentication, List.of(STUDY_ID, "OTHER"))).isTrue();
  }

  @Test
  public void authorizeReadAll_deniesWhenUserCannotReadOneStudy() {
    val authentication = userAuthentication(false, List.of(), List.of(STUDY_ID));

    assertThat(studySecurity.authorizeReadAll(authentication, List.of(STUDY_ID, "OTHER")))
        .isFalse();
  }

  @Test
  public void authorizeReadAll_grantsServiceAndAdmin() {
    val studies = List.of(STUDY_ID, "OTHER");

    assertThat(studySecurity.authorizeReadAll(serviceAuthentication(), studies)).isTrue();
    assertThat(
            studySecurity.authorizeReadAll(userAuthentication(true, List.of(), List.of()), studies))
        .isTrue();
  }

  @Test
  public void authorizeReadAll_grantsEmptyStudyList() {
    val authentication = userAuthentication(false, List.of(), List.of());

    assertThat(studySecurity.authorizeReadAll(authentication, List.of())).isTrue();
  }

  private void givenAnalysesInStudies(List<String> analysisIds, Set<String> studyIds) {
    val analysisService = mock(AnalysisService.class);
    when(analysisService.getStudyIds(analysisIds)).thenReturn(studyIds);
    ReflectionTestUtils.setField(studySecurity, "analysisService", analysisService);
  }

  @Test
  public void authorizeReadAnalyses_grantsWhenUserCanReadEveryStudy() {
    val analysisIds = List.of("AN-1", "AN-2");
    givenAnalysesInStudies(analysisIds, Set.of(STUDY_ID, "OTHER"));
    val authentication = userAuthentication(false, List.of(), List.of(STUDY_ID, "OTHER"));

    assertThat(studySecurity.authorizeReadAnalyses(authentication, analysisIds)).isTrue();
  }

  @Test
  public void authorizeReadAnalyses_deniesWhenOneAnalysisIsInUnreadableStudy() {
    val analysisIds = List.of("AN-1", "AN-2");
    givenAnalysesInStudies(analysisIds, Set.of(STUDY_ID, "OTHER"));
    val authentication = userAuthentication(false, List.of(), List.of(STUDY_ID));

    assertThat(studySecurity.authorizeReadAnalyses(authentication, analysisIds)).isFalse();
  }

  @Test
  public void authorizeReadAnalyses_grantsUnknownIdsSoTheyFailAsNotFound() {
    val analysisIds = List.of("MISSING");
    givenAnalysesInStudies(analysisIds, Set.of());
    val authentication = userAuthentication(false, List.of(), List.of());

    assertThat(studySecurity.authorizeReadAnalyses(authentication, analysisIds)).isTrue();
  }

  @Test
  public void restrictedFields_visibleToEditorAdminAndService() {
    assertThat(
            studySecurity.canViewRestrictedAnalysisFields(
                userAuthentication(false, List.of(STUDY_ID), List.of()), STUDY_ID))
        .isTrue();
    assertThat(
            studySecurity.canViewRestrictedAnalysisFields(
                userAuthentication(true, List.of(), List.of()), STUDY_ID))
        .isTrue();
    assertThat(studySecurity.canViewRestrictedAnalysisFields(serviceAuthentication(), STUDY_ID))
        .isTrue();
  }

  @Test
  public void restrictedFields_hiddenFromReadOnlyUser() {
    val authentication = userAuthentication(false, List.of("OTHER"), List.of(STUDY_ID));

    assertThat(studySecurity.canViewRestrictedAnalysisFields(authentication, STUDY_ID)).isFalse();
    assertThat(studySecurity.canViewRestrictedAnalysisFields(authentication, "OTHER")).isTrue();
  }

  @Test
  public void restrictedFieldsInAllStudies_onlyForServiceAndAdmin() {
    assertThat(studySecurity.canViewRestrictedAnalysisFieldsInAllStudies(serviceAuthentication()))
        .isTrue();
    assertThat(
            studySecurity.canViewRestrictedAnalysisFieldsInAllStudies(
                userAuthentication(true, List.of(), List.of())))
        .isTrue();
    assertThat(
            studySecurity.canViewRestrictedAnalysisFieldsInAllStudies(
                userAuthentication(false, List.of(STUDY_ID), List.of())))
        .isFalse();
    assertThat(studySecurity.canViewRestrictedAnalysisFieldsInAllStudies(null)).isFalse();
  }

  @Test
  public void restrictedFieldsInAllStudies_otherProviderAlwaysVisible() {
    val otherProvider =
        StudySecurity.builder()
            .studyPrefix("STUDY.")
            .studySuffix(".WRITE")
            .systemScope("song.WRITE")
            .provider("keycloak")
            .build();

    assertThat(otherProvider.canViewRestrictedAnalysisFieldsInAllStudies(null)).isTrue();
    assertThat(
            otherProvider.canViewRestrictedAnalysisFields(
                userAuthentication(false, List.of(), List.of(STUDY_ID)), STUDY_ID))
        .isTrue();
  }

  @Test
  public void userWithoutStudy_cannotReadOrWrite() {
    val authentication = userAuthentication(false, List.of("OTHER"), List.of("OTHER"));

    assertThat(studySecurity.authorizeRead(authentication, STUDY_ID)).isFalse();
    assertThat(studySecurity.authorize(authentication, STUDY_ID)).isFalse();
  }
}
