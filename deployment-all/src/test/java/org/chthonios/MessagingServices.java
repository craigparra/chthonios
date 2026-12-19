package org.chthonios;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;

/** Service mains with only their own reactor modules and an empty working directory and environment. */
final class MessagingServices implements AutoCloseable {
    private static final boolean PACKAGED = Boolean.getBoolean("messaging.packaged");
    private static final Path ROOT = Path.of("..").toAbsolutePath().normalize();
    private final Path home;
    private final List<Process> processes = new ArrayList<>();

    MessagingServices(Path home) { this.home = home; }

    void start(MessagingFixture fixture, String profile, String broker) throws Exception {
        var names = List.of("http", "mail", "inbox", "message");
        for (String name : names) {
            var directory = Files.createDirectory(home.resolve(name));
            try (var stream = Files.newOutputStream(directory.resolve("fixture.properties"))) {
                fixture.service(name, profile, broker).store(stream, null);
            }
            var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Duser.home=" + directory, "-Xmx256m", "-XX:ActiveProcessorCount=2", "-XX:TieredStopAtLevel=1"));
            if (name.equals("http")) {
                command.add("-Djavax.net.ssl.trustStore=" + fixture.store);
                command.add("-Djavax.net.ssl.trustStorePassword=fixture");
            }
            var module = (name.equals("http") || name.equals("mail") ? "bus-" : "api-") + name;
            if (PACKAGED && !name.equals("message")) command.addAll(List.of("-jar", artifact(module, true)));
            else command.addAll(List.of("-cp", classpath(module), "org.chthonios." + name + ".Application"));
            command.add("--spring.config.additional-location=file:./fixture.properties");
            command.add("--logging.level.org.chthonios." + name + ".Application=INFO");
            var builder = new ProcessBuilder(command).directory(directory.toFile()).redirectErrorStream(true)
                    .redirectOutput(directory.resolve("startup.log").toFile());
            builder.environment().clear();
            processes.add(builder.start());
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        for (int i = 0; i < names.size(); i++) {
            var name = names.get(i);
            var log = home.resolve(name).resolve("startup.log");
            while (!Files.readString(log).contains("Started Application in ")) {
                if (!processes.get(i).isAlive() || System.nanoTime() >= deadline
                        || Files.readString(log).contains("Application run failed")) {
                    throw new IOException(name + " process failed to start");
                }
                Thread.sleep(100);
            }
        }
    }

    private static String artifact(String name, boolean executable) throws IOException {
        try (var paths = Files.list(ROOT.resolve(name).resolve("target"))) {
            var jars = paths.filter(path -> path.getFileName().toString()
                    .matches(name + "-[0-9].*" + (executable ? "-exec" : "") + "\\.jar"))
                    .filter(path -> executable || !path.toString().matches(".*-(exec|sources|javadoc|tests)\\.jar"))
                    .toList();
            if (jars.size() != 1) throw new IOException("Expected one built artifact for " + name);
            return jars.getFirst().toString();
        }
    }

    private String classpath(String module) throws IOException {
        List<String> entries = new ArrayList<>();
        List<String> dependencies = new ArrayList<>();
        for (String item : System.getProperty("surefire.test.class.path").split(File.pathSeparator)) {
            Path path = Path.of(item).toAbsolutePath().normalize();
            if (!path.startsWith(ROOT)) {
                // Only the APIs ship Boot's default web security auto-configuration. Both
                // adapters authenticate cluster HTTP inside their own exchange handlers.
                String jar = path.getFileName().toString();
                if (module.startsWith("bus-") && jar.startsWith("spring-boot-security-")) continue;
                if (jar.startsWith("spring-boot-ldap-")) continue;
                dependencies.add(item);
                continue;
            }
            String name = ROOT.relativize(path).getName(0).toString();
            if (name.equals(module) || name.equals("core") || name.equals("core-api")
                    || (module.equals("api-message") && name.startsWith("spi-message"))) {
                entries.add(PACKAGED ? artifact(name, false) : item);
            }
        }
        if (PACKAGED) {
            // Use the gateway's own dependency versions. Maven resolves some differently
            // for the bundle. Only the mail transport adds another third-party dependency.
            dependencies.removeIf(path -> !Path.of(path).getFileName().toString().startsWith("angus-mail-"));
            var lib = Files.createDirectory(home.resolve("message/lib"));
            try (var gateway = new JarFile(artifact(module, true))) {
                for (var entry : gateway.stream().filter(e -> e.getName().startsWith("BOOT-INF/lib/")
                        && e.getName().endsWith(".jar")).toList()) {
                    String name = Path.of(entry.getName()).getFileName().toString();
                    if (name.startsWith("core-") || name.matches("spi-message-[0-9].*")) continue;
                    try (var source = gateway.getInputStream(entry)) {
                        Files.copy(source, lib.resolve(name));
                    }
                }
            }
            dependencies.add(lib.resolve("*").toString());
        }
        entries.addAll(dependencies);
        return String.join(File.pathSeparator, entries);
    }

    @Override public void close() throws InterruptedException {
        processes.forEach(Process::destroy);
        for (var process : processes) {
            if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroyForcibly().waitFor();
        }
    }
}
