package bio.overture.song.server.security.authz;

import bio.overture.song.server.security.AccessDecision;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("pcglauthz")
public class AuthZAuthorizationService {

  /** A user has admin access if they have the `data_admin` flag. */
  public AccessDecision checkAdmin(AuthZUserClaims claims) {
    if (claims.isDataAdmin()) {
      return AccessDecision.grant("data_admin");
    }
    return AccessDecision.deny("not data_admin");
  }

  /**
   * A user can edit a study if they have that study in their `editable_studies` list, or they are
   * an admin
   */
  public AccessDecision checkEditStudy(AuthZUserClaims claims, String studyId) {
    if (claims.isDataAdmin()) {
      return AccessDecision.grant("data_admin");
    }
    if (claims.getEditableStudies().contains(studyId)) {
      return AccessDecision.grant("study in editable_studies");
    }
    return AccessDecision.deny("study not in editable_studies");
  }

  /**
   * A user can read a study if they have that study in their `readable_studies` or
   * `editable_studies` list, or they are an admin
   */
  public AccessDecision checkReadStudy(AuthZUserClaims claims, String studyId) {
    if (claims.isDataAdmin()) {
      return AccessDecision.grant("data_admin");
    }
    if (claims.getReadableStudies().contains(studyId)) {
      return AccessDecision.grant("study in readable_studies");
    }
    // Editable studies are included so that read access never depends on AuthZ also listing a
    // study the user can edit as readable.
    if (claims.getEditableStudies().contains(studyId)) {
      return AccessDecision.grant("study in editable_studies");
    }
    return AccessDecision.deny("study not in readable_studies or editable_studies");
  }
}
