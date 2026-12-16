package bio.overture.song.server.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import lombok.SneakyThrows;
import org.junit.jupiter.api.Test;

public class RestrictedAnalysisFieldsTest {

  private static final ObjectMapper MAPPER = new ObjectMapper();

  private static final Predicate<String> VIEW_NONE = studyId -> false;
  private static final Predicate<String> VIEW_ALL = studyId -> true;

  @SneakyThrows
  private static JsonNode json(String value) {
    return MAPPER.readTree(value.replace('\'', '"'));
  }

  @Test
  public void hidden_removesTopLevelAndNestedFields() {
    JsonNode tree =
        json(
            "{'studyId':'S1','submitter_experiment_ids':['X1'],"
                + "'experiment':{'submitter_experiment_ids':['X2'],'platform':'ILLUMINA'},"
                + "'samples':[{'submitter_experiment_ids':['X3'],'sampleType':'DNA'}]}");

    boolean removed = RestrictedAnalysisFields.redact(tree, VIEW_NONE);

    assertThat(removed).isTrue();
    assertThat(tree)
        .isEqualTo(
            json(
                "{'studyId':'S1','experiment':{'platform':'ILLUMINA'},"
                    + "'samples':[{'sampleType':'DNA'}]}"));
  }

  @Test
  public void visible_keepsAllFields() {
    JsonNode tree = json("{'studyId':'S1','experiment':{'submitter_experiment_ids':['X1']}}");
    JsonNode original = tree.deepCopy();

    boolean removed = RestrictedAnalysisFields.redact(tree, VIEW_ALL);

    assertThat(removed).isFalse();
    assertThat(tree).isEqualTo(original);
  }

  @Test
  public void hidden_removesFieldWhenStringOrArray() {
    for (String value : List.of("'X1'", "['X1','X2']")) {
      JsonNode tree =
          json("{'studyId':'S1','experiment':{'submitter_experiment_ids':" + value + "}}");

      assertThat(RestrictedAnalysisFields.redact(tree, VIEW_NONE)).as(value).isTrue();
      assertThat(tree).as(value).isEqualTo(json("{'studyId':'S1','experiment':{}}"));
    }
  }

  @Test
  public void list_decidesPerAnalysisStudy() {
    JsonNode tree =
        json(
            "[{'studyId':'S1','submitter_experiment_ids':['X1']},"
                + "{'studyId':'S2','submitter_experiment_ids':['X2']}]");

    RestrictedAnalysisFields.redact(tree, Set.of("S2")::contains);

    assertThat(tree)
        .isEqualTo(json("[{'studyId':'S1'},{'studyId':'S2','submitter_experiment_ids':['X2']}]"));
  }

  @Test
  public void wrapperWithoutStudyId_redactsAnalysesInside() {
    // Shape of GetAnalysisResponse from the paginated endpoint
    JsonNode tree =
        json("{'totalAnalyses':1,'analyses':[{'studyId':'S1','submitter_experiment_ids':['X1']}]}");

    RestrictedAnalysisFields.redact(tree, VIEW_NONE);

    assertThat(tree).isEqualTo(json("{'totalAnalyses':1,'analyses':[{'studyId':'S1'}]}"));
  }

  @Test
  public void hiddenStudy_nestedStudyIdCannotUnhide() {
    JsonNode tree =
        json("{'studyId':'S1','donor':{'studyId':'S2','submitter_experiment_ids':['X1']}}");

    RestrictedAnalysisFields.redact(tree, Set.of("S2")::contains);

    assertThat(tree).isEqualTo(json("{'studyId':'S1','donor':{'studyId':'S2'}}"));
  }

  @Test
  public void objectWithoutStudy_isNotRedacted() {
    JsonNode tree = json("{'submitter_experiment_ids':['X1']}");

    boolean removed = RestrictedAnalysisFields.redact(tree, VIEW_NONE);

    assertThat(removed).isFalse();
    assertThat(tree).isEqualTo(json("{'submitter_experiment_ids':['X1']}"));
  }
}
