package org.chthonios.core.logging;

import ch.qos.logback.core.boolex.PropertyConditionBase;
import org.springframework.core.env.Environment;

import java.util.Arrays;

/** Selects the readable console encoder using the Spring environment supplied by Boot to Logback. */
public class ConsoleProfileCondition extends PropertyConditionBase {

    @Override
    public boolean evaluate() {
        var environment = (Environment) getContext().getObject(Environment.class.getName());
        if (isDefined("standaloneConsole") || environment.matchesProfiles("default", "compose", "docker", "docker-cluster", "in-memory")) {
            return true;
        }
        var profiles = environment.getActiveProfiles();
        if (profiles.length == 0) profiles = environment.getDefaultProfiles();
        return Arrays.stream(profiles).anyMatch(profile -> profile.startsWith("ide-"));
    }
}
