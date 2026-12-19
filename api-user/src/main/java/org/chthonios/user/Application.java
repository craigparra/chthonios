package org.chthonios.user;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/** User directory entry point. Sources register through Spring Boot auto-configuration. */
@SpringBootApplication(scanBasePackages = {
        "org.chthonios.user.api", "org.chthonios.user.bus", "org.chthonios.user.conf", "org.chthonios.user.connect",
        "org.chthonios.user.directory", "org.chthonios.user.link", "org.chthonios.user.preference", "org.chthonios.user.profile", "org.chthonios.user.resolve", "org.chthonios.user.service", "org.chthonios.user.store",
        PACKAGE_CACHE_SDK, PACKAGE_CORE_API, PACKAGE_CORE_BUS, PACKAGE_CORE_CONF_JACKSON, PACKAGE_CORE_SDK
})
@Component("userApplication")
public class Application {
    /** Starts the user service. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
