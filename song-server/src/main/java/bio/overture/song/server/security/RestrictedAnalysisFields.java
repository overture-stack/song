package bio.overture.song.server.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;
import java.util.function.Predicate;
import lombok.NonNull;

/** Removes restricted analysis fields from a JSON tree, deciding per study. */
public final class RestrictedAnalysisFields {

  /** Field names that {@link #redact} removes, at any depth. */
  public static final Set<String> FIELD_NAMES = Set.of("submitter_experiment_ids");

  private static final String STUDY_ID = "studyId";

  private RestrictedAnalysisFields() {}

  /**
   * Removes {@link #FIELD_NAMES} in place from every object that belongs to a study for which
   * {@code canViewRestrictedFields} returns false.
   *
   * <p>An object belongs to a study when it, or an object containing it, has a textual `studyId`
   * field. Objects that belong to no study are left unchanged. Once an object's fields are removed,
   * they are also removed from every object inside it, even if a nested object names a different
   * study.
   *
   * @param tree JSON tree, modified in place
   * @param canViewRestrictedFields returns false for a studyId whose objects should have the fields
   *     removed
   * @return true if any field was removed
   */
  public static boolean redact(
      @NonNull JsonNode tree, @NonNull Predicate<String> canViewRestrictedFields) {
    return redact(tree, canViewRestrictedFields, false);
  }

  private static boolean redact(
      JsonNode node, Predicate<String> canViewRestrictedFields, boolean hidden) {
    boolean removed = false;

    if (node.isObject()) {
      ObjectNode object = (ObjectNode) node;
      JsonNode studyId = object.get(STUDY_ID);
      if (studyId != null && studyId.isTextual()) {
        hidden = hidden || !canViewRestrictedFields.test(studyId.asText());
      }
      if (hidden) {
        for (String fieldName : FIELD_NAMES) {
          removed |= object.remove(fieldName) != null;
        }
      }
    }

    for (JsonNode child : node) {
      removed |= redact(child, canViewRestrictedFields, hidden);
    }
    return removed;
  }
}
