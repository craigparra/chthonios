package org.chthonios;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.env.OriginTrackedMapPropertySource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.ConfigurableEnvironment;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Pins every setting that a profile's files give this deployment, as written, before placeholders are resolved.
 *
 * <p>Other deployments import some of these files. A change for one of them must not reach this one unseen. After an
 * intended change, copy {@code target/settings/<profile>.txt} over the recorded file.</p>
 */
class SharedSettingsTest {

    @ParameterizedTest
    @ValueSource(strings = {"standalone", "in-memory"})
    void theProfileKeepsItsSettings(String profile) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withPropertyValues("spring.profiles.active=" + profile)
                .run(context -> {
                    var actual = settings(context.getEnvironment());
                    var written = Path.of("target/settings", profile + ".txt");
                    Files.createDirectories(written.getParent());
                    Files.writeString(written, actual);
                    assertEquals(Files.readString(Path.of("src/test/resources/settings", profile + ".txt")), actual);
                });
    }

    private static String settings(ConfigurableEnvironment environment) {
        var settings = new TreeMap<String, Object>();
        for (var source : environment.getPropertySources()) {
            if (source instanceof OriginTrackedMapPropertySource file) {
                for (var name : file.getPropertyNames()) {
                    if (!name.equals("spring.config.import") && !name.equals("spring.config.activate.on-profile")) {
                        settings.putIfAbsent(name, file.getProperty(name));
                    }
                }
            }
        }
        return settings.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("\n", "", "\n"));
    }
}
