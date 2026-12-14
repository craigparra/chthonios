package org.chthonios.iac.conf;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.junit.jupiter.api.Assertions.assertEquals;

class IacApplicationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(IacApplication.class);

    @Test
    void defaultsToTheImplicitIacRegistration() {
        runner.run(context -> assertEquals("iac", context.getBean(IacApplication.class).id()));
    }

    @Test
    void bindsTheConfiguredApplicationId() {
        runner.withPropertyValues("chthonios.service.iac.application-id=compute")
                .run(context -> assertEquals("compute", context.getBean(IacApplication.class).id()));
    }
}
