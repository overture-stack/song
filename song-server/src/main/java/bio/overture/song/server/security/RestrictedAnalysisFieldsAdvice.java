package bio.overture.song.server.security;

import bio.overture.song.server.controller.AnalysisController;
import bio.overture.song.server.controller.ExportController;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import lombok.NonNull;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.AbstractJackson2HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Runs {@link RestrictedAnalysisFields#redact} on the JSON bodies of {@link AnalysisController} and
 * {@link ExportController} responses, asking {@link StudySecurity#canViewRestrictedAnalysisFields}
 * for each study.
 *
 * <p>Returns the body unchanged when there is no {@link StudySecurity} bean.
 */
@ControllerAdvice(assignableTypes = {AnalysisController.class, ExportController.class})
public class RestrictedAnalysisFieldsAdvice implements ResponseBodyAdvice<Object> {

  private final ObjectMapper objectMapper;
  private final ObjectProvider<StudySecurity> studySecurityProvider;

  public RestrictedAnalysisFieldsAdvice(
      @NonNull ObjectMapper objectMapper,
      @NonNull ObjectProvider<StudySecurity> studySecurityProvider) {
    this.objectMapper = objectMapper;
    this.studySecurityProvider = studySecurityProvider;
  }

  @Override
  public boolean supports(
      MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
    return AbstractJackson2HttpMessageConverter.class.isAssignableFrom(converterType);
  }

  @Override
  public Object beforeBodyWrite(
      Object body,
      MethodParameter returnType,
      MediaType selectedContentType,
      Class<? extends HttpMessageConverter<?>> selectedConverterType,
      ServerHttpRequest request,
      ServerHttpResponse response) {
    StudySecurity studySecurity = studySecurityProvider.getIfAvailable();
    if (body == null || studySecurity == null) {
      return body;
    }

    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null
        && studySecurity.canViewRestrictedAnalysisFieldsInAllStudies(authentication)) {
      return body;
    }

    JsonNode tree = objectMapper.valueToTree(body);
    boolean removed =
        RestrictedAnalysisFields.redact(
            tree, canViewRestrictedFields(studySecurity, authentication));

    // Only replace the body when something was removed, so an unchanged body is returned as is.
    return removed ? tree : body;
  }

  /**
   * Returns a predicate that asks {@link StudySecurity#canViewRestrictedAnalysisFields} once per
   * studyId and remembers the answer. With no authentication, it returns false for every studyId.
   */
  private static Predicate<String> canViewRestrictedFields(
      StudySecurity studySecurity, Authentication authentication) {
    Map<String, Boolean> decisions = new HashMap<>();
    return studyId ->
        decisions.computeIfAbsent(
            studyId,
            id ->
                authentication != null
                    && studySecurity.canViewRestrictedAnalysisFields(authentication, id));
  }
}
