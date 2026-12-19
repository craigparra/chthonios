package org.chthonios.core.sdk;

import org.junit.jupiter.api.Test;
import org.springframework.boot.info.BuildProperties;
import org.springframework.boot.info.GitProperties;

import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BuildVersionTest {

    private static Properties properties(String... pairs) {
        var properties = new Properties();
        for (int i = 0; i < pairs.length; i += 2) properties.setProperty(pairs[i], pairs[i + 1]);
        return properties;
    }

    private static final String COMMIT = "57e0b06a11111111111111111111111111111111";

    @Test
    void aPreReleaseCarriesItsCommit() {
        var build = new BuildProperties(properties("version", "0.0.0-RC"));
        assertEquals("v0.0.0-RC+57e0b06",
                BuildVersion.describe(build, new GitProperties(properties("commit.id", COMMIT)), ""));
        assertEquals("v0.0.0-RC+57e0b06.dirty",
                BuildVersion.describe(build, new GitProperties(properties("commit.id", COMMIT, "dirty", "true")), ""));
    }

    @Test
    void aReleaseDoesNot() {
        assertEquals("v1.2.0", BuildVersion.describe(new BuildProperties(properties("version", "1.2.0")),
                new GitProperties(properties("commit.id", COMMIT)), ""));
    }

    @Test
    void withoutABuildTheImageTagOrDevelopmentIsUsed() {
        assertEquals("1.4", BuildVersion.describe(null, null, "example/chthonios:1.4"));
        assertEquals("development", BuildVersion.describe(null, null, ""));
    }
}
