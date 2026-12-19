package org.chthonios.mail;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.stereotype.Component;

import static org.chthonios.core.conf.Components.*;

/** Standalone deployment of the named SMTP adapters. */
@SpringBootApplication
@Component("mailApplication")
@ComponentScan(basePackages = {
        PACKAGE_CORE_API,
        PACKAGE_CORE_SDK,
        PACKAGE_CORE_BUS,
        PACKAGE_CORE_CONF_JACKSON,
        "org.chthonios.mail"
})
public class Application {
    /** Starts the mail service. */
    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }
}
