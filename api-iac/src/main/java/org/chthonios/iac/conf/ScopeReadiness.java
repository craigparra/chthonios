package org.chthonios.iac.conf;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;
import org.apache.commons.codec.digest.DigestUtils;
import org.chthonios.iac.service.scope.ScopeLimits;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Operator acknowledgement covers writers outside this process. The database
 * fence prevents an already-running replica from continuing under a stale mode. */
@Component
public final class ScopeReadiness {
    private static final String PROTOCOL = "scope-v1";
    // A display-key development writer must never share active projections
    // with writers using normalized candidate, join and partition keys.
    private static final String KEY_FORMAT = "sql-keys-v1";
    private final JdbcTemplate jdbc;
    private final String configuration;
    private final boolean requested;
    private final String replacing;
    // Private per-process diagnostics only. No public health or metric tags.
    private final LongAdder retries = new LongAdder();
    private final LongAdder rejected = new LongAdder();

    /** Counts a scope transaction that was retried. */
    public void retried() { retries.increment(); }
    /** Returns how many scope transactions were retried. */
    public long retries() { return retries.sum(); }
    /** Counts a change refused because its basis was no longer valid. */
    public void rejectedBasis() { rejected.increment(); }
    /** Returns how many changes were refused for an invalid basis. */
    public long rejectedBases() { return rejected.sum(); }

    /** Creates the check from this writer's settings and the configuration installed in the database. */
    public ScopeReadiness(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeLimits limits,
                          @Value("${chthonios.service.iac.scope.compatible-writers:}") String acknowledgement,
                          @Value("${chthonios.service.iac.scope.issuer:}") String issuer,
                          @Value("${chthonios.service.iac.scope.domain:}") String domain,
                          @Value("${chthonios.service.iac.scope.replace-writer-config:}") String replacing) {
        this.replacing = replacing;
        this.jdbc = jdbc;
        requested = !acknowledgement.isBlank();
        configuration = PROTOCOL.equals(acknowledgement) && !issuer.isBlank() && !domain.isBlank()
                ? DigestUtils.sha256Hex(new ObjectMapper().writeValueAsString(List.of(PROTOCOL,KEY_FORMAT,issuer,domain,limits)))
                : null;
    }

    private String installed() {
        var rows = jdbc.queryForList("""
                select writer_config from scope_runtime where singleton=1 and writer_protocol=?
                """,String.class,PROTOCOL);
        if (rows.size() != 1) throw new IllegalStateException("Incompatible scope migrations");
        return rows.getFirst();
    }

    /** Called at startup under the same configuration fence as admission. */
    public void initialize() {
        var previous = installed();
        if (requested && configuration == null)
            throw new IllegalStateException("Expected compatible writers, issuer and domain");
        if (configuration != null && configuration.equals(previous)) return;
        // A deliberate issuer rotation can replace a specific pin under the
        // fence. Never accept a missing pin over pre-existing declarations.
        if (configured(jdbc) && (configuration == null || !replacing.equals(previous)))
            throw new IllegalStateException("Cannot change writer configuration with active scope declarations");
        if (!Objects.equals(previous,configuration))
            jdbc.update("update scope_runtime set writer_config=? where singleton=1", configuration);
    }

    /** Returns whether any scope or scope policy is declared, even one that has not been compiled. */
    public static boolean configured(JdbcTemplate jdbc) {
        if (!jdbc.queryForList("select 1 from scope_instance limit 1").isEmpty()
                || !jdbc.queryForList("select 1 from scope_policy_binding limit 1").isEmpty()
                || !jdbc.queryForList("select 1 from scope_policy limit 1").isEmpty()) return true;
        for (String kind : List.of("resourcescope","resourcescopebinding","resourcescopepolicy","resourcescopepolicybinding")) {
            if (!jdbc.queryForList("select 1 from resources where api_version=? and kind=? limit 1",
                    "iac.chthonios.org/v1",kind).isEmpty()) return true;
        }
        return false;
    }

    /** Refuses to write when this instance's scope configuration differs from the one installed in the database. */
    public void verifyWriter() {
        if ((requested && configuration == null) || !Objects.equals(configuration,installed()))
            throw new IllegalStateException("Incompatible IAC writer");
    }

    /** Refuses to use scopes unless they are configured here and every writer is compatible. */
    public void requireCompatibleWriters() {
        if (configuration == null) throw new IllegalStateException("ResourceScope unavailable");
        verifyWriter();
    }
}
