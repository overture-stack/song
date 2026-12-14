package bio.overture.song.server.security.authz;

/**
 * AuthZ could not give a usable answer to a service token verification request. This covers AuthZ
 * being unreachable, responding with an unexpected status, or responding without a boolean
 * `result`. It does not represent a token that AuthZ rejected.
 */
public class AuthZServiceVerificationException extends RuntimeException {

  public AuthZServiceVerificationException(String message) {
    super(message);
  }

  public AuthZServiceVerificationException(String message, Throwable cause) {
    super(message, cause);
  }
}
