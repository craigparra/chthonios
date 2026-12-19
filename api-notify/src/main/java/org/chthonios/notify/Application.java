package org.chthonios.notify;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/** Notification service entry point. */
@SpringBootApplication(scanBasePackages = {
        "org.chthonios.notify.api", "org.chthonios.notify.bus", "org.chthonios.notify.conf",
        "org.chthonios.notify.service", "org.chthonios.notify.types",
        PACKAGE_CORE_API, PACKAGE_CORE_BUS, PACKAGE_CORE_CONF_JACKSON, PACKAGE_CORE_SDK
})
@Component("notifyApplication")
public class Application {
    /** Starts the notification service. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
