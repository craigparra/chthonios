package org.chthonios.core.lang;

public class StringUtils {

    public static String toSlug(String input) {
        if (org.apache.commons.lang3.StringUtils.isBlank(input)) {
            return "";
        }

        String clean = org.apache.commons.lang3.StringUtils.stripAccents(input);
        clean = org.apache.commons.lang3.StringUtils.lowerCase(clean);
        clean = clean.replace("_", " ");
        clean = clean.replaceAll("[^a-z0-9\\s-]", "");

        return clean.trim().replaceAll("\\s+", "-").replaceAll("-+", "-");
    }
}
