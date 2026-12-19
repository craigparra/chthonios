package org.chthonios.user.profile;

import org.chthonios.user.spi.SourcePrincipal;
import tools.jackson.databind.JsonNode;

/**
 * One independent part of a profile. A section that fails never fails the profile. Return the body, or throw
 * {@link Unknown} when the section cannot say; any other exception, and a null body, report the section as failed.
 */
public interface ProfileSection {
    /** Unique, stable section name. Sections appear in name order. */
    String name();

    /** True when the section has anything to say about this principal. */
    boolean applies(SourcePrincipal principal);

    /** Loads the section for a principal of the realm, withholding what the viewer may not see. */
    JsonNode load(String realm, SourcePrincipal principal, Viewer viewer);

    /**
     * Who is reading the profile. {@code full} means the viewer holds {@code user:profile} and may see other
     * principals' links and unverified matches.
     */
    record Viewer(String subject, boolean full) {}

    /** Reports the section as {@code unknown}. The code is a fixed string, never exception text or data. */
    final class Unknown extends RuntimeException {
        private final String code;

        /** Creates a failure whose outcome is unknown. */
        public Unknown(String code) {
            super(code, null, false, false);
            this.code = code;
        }

        /** Returns the code that identifies the failure. */
        public String code() { return code; }
    }
}
