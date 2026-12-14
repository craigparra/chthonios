package org.chthonios.core.lang;


/**
 * <p>Common utility methods for handling xxceptions.</p>
 *
 * @since 1.0.0
 */
public class ExceptionUtils {

    /**
     * Returns {@code true} when logging should be suppressed for the given exception.
     *
     * <p>Logging is suppressed for well-known operational exceptions (e.g. 400, 401, 403, 404, 503)
     * to avoid noise in production logs.  {@link RemoteException} instances are delegated to
     * {@link #loggingIsSuppressedFor(RemoteException)}.</p>
     *
     * @param exception the exception to test
     * @return {@code true} if the exception type is one for which logging is suppressed
     */
    public static boolean loggingIsSuppressedFor(Throwable exception) {
        switch (exception) {
            case BadRequestException e -> {
                return true;
            }
            case InvalidCredentialException e -> {
                return true;
            }
            case ResourceNotFoundException e -> {
                return true;
            }
            case ServiceUnavailableException e -> {
                return true;
            }
            case UnauthorisedAccessException e -> {
                return true;
            }
            case UnauthenticatedAccessException e -> {
                return true;
            }
            case RemoteException e -> {
                return loggingIsSuppressedFor(e);
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * Returns {@code true} when logging should be suppressed for the given {@link RemoteException}.
     *
     * <p>Delegates suppression decisions for exceptions that crossed the bus boundary, matching
     * on the fully-qualified remote exception class name.</p>
     *
     * @param exception the remote exception to test
     * @return {@code true} if the remote exception type is one for which logging is suppressed
     */
    public static boolean loggingIsSuppressedFor(RemoteException exception) {
        switch (exception.getRemoteExceptionName()) {
            case "org.chthonios.core.lang.BadRequestException",
                 "org.chthonios.core.lang.ConflictException",
                 "org.chthonios.core.lang.UnauthenticatedAccessException",
                 "org.chthonios.core.lang.UnauthorisedAccessException",
                 "org.chthonios.core.lang.ServiceUnavailableException",
                 "org.chthonios.core.lang.ResourceNotFoundException",
                 "org.chthonios.core.lang.InteractiveLoginRequiredException",
                 "org.chthonios.core.lang.InvalidCredentialException",
                 "org.apache.camel.ExchangeTimedOutException" -> {
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /**
     * Returns {@code true} when logging should <em>not</em> be suppressed for the given exception.
     *
     * @param exception the exception to test
     * @return {@code true} if the exception type is one for which logging is not suppressed
     */
    public static boolean loggingIsNotSuppressedFor(Throwable exception) {
        return !loggingIsSuppressedFor(exception);
    }
}
