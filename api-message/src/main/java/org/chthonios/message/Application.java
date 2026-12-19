package org.chthonios.message;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/** Gateway entry point. Plugins register through Spring Boot auto-configuration. */
@SpringBootApplication(scanBasePackages = {
        "org.chthonios.message.api", "org.chthonios.message.bus", "org.chthonios.message.conf",
        "org.chthonios.message.resolve", "org.chthonios.message.service",
        PACKAGE_CORE_API, PACKAGE_CORE_BUS, PACKAGE_CORE_CONF_JACKSON, PACKAGE_CORE_SDK
})
@Component("messageApplication")
public class Application {
    /** Starts the message service. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
