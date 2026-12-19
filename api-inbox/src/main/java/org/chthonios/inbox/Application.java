package org.chthonios.inbox;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/** Standalone inbox service. */
@SpringBootApplication(scanBasePackages = {
        "org.chthonios.inbox.api", "org.chthonios.inbox.bus", "org.chthonios.inbox.conf",
        "org.chthonios.inbox.store", "org.chthonios.inbox.service", "org.chthonios.inbox.stream",
        PACKAGE_CORE_API, PACKAGE_CORE_BUS, PACKAGE_CORE_CONF_JACKSON, PACKAGE_CORE_SDK
})
@Component("inboxApplication")
public class Application {
    /** Starts the inbox service. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
