package org.chthonios.iac.service.scope;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import static org.chthonios.core.conf.Components.JDBC_TEMPLATE_IAC;

/** Immutable records shared by replicas. The handle itself never enters SQL. */
@Component
final class BasisRecords {
    /** Identifies where a basis was issued, so that another deployment refuses it. */
    record Context(String issuer, String domain, int version) {}
    private record Row(String context, long expiry, String stamps) {}

    private final JdbcTemplate jdbc;
    private final ScopeLimits limits;
    private final Context context;
    private final long ttl;
    private final SecureRandom random = new SecureRandom();
    private final ObjectMapper mapper = new ObjectMapper();

    BasisRecords(@Qualifier(JDBC_TEMPLATE_IAC) JdbcTemplate jdbc, ScopeLimits limits,
                 @Value("${chthonios.service.iac.scope.issuer:}") String issuer,
                 @Value("${chthonios.service.iac.scope.domain:}") String domain,
                 @Value("${chthonios.service.iac.scope.basis-ttl:PT15M}") Duration ttl) {
        this.jdbc = jdbc;
        this.limits = limits;
        this.context = new Context(issuer, domain, 1);
        this.ttl = ttl.toMillis();
        ScopeTypes.require(this.ttl > 0, "Expected positive basis lifetime");
    }

    /** Returns the issuing context. Fails when the issuer or domain is not configured. */
    Context context() throws InvalidBasis {
        if (context.issuer().isBlank() || context.domain().isBlank()) throw new InvalidBasis();
        return context;
    }

    private static String digest(byte[] handle) throws GeneralSecurityException {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(handle));
    }

    // A copied digest cannot authenticate an edited expiry, context or vector.
    private static byte[] tag(byte[] handle, String context, long expiry, String stamps)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(handle, "HmacSHA256"));
        return mac.doFinal((context + "\n" + expiry + "\n" + stamps).getBytes(StandardCharsets.UTF_8));
    }

    /** Stores a basis for a set of scope stamps and returns its token. It also removes one page of expired bases. */
    Basis issue(List<Stamp> vector) throws GeneralSecurityException, InvalidBasis {
        String owner = mapper.writeValueAsString(context());
        jdbc.update("""
                delete from scope_basis where token_hash in (
                    select token_hash from scope_basis where expires_at<=? order by expires_at limit ?
                )
                """, System.currentTimeMillis(), limits.getPage());
        byte[] handle = new byte[32];
        random.nextBytes(handle);
        String json = mapper.writeValueAsString(vector);
        long expiry = Math.addExact(System.currentTimeMillis(), ttl);
        String sealed = HexFormat.of().formatHex(tag(handle, owner, expiry, json)) + json;
        jdbc.update("insert into scope_basis(token_hash,issuing_context,expires_at,stamps) values(?,?,?,?)",
                digest(handle), owner, expiry, sealed);
        return new Basis(HexFormat.of().formatHex(handle), vector, Instant.ofEpochMilli(expiry));
    }

    /** Loads a basis by its token. Refuses one that is malformed, unknown, expired or from another context. */
    Basis load(String token) throws GeneralSecurityException, InvalidBasis {
        if (token == null || !token.matches("[0-9a-f]{64}")) throw new InvalidBasis();
        byte[] handle = HexFormat.of().parseHex(token);
        var rows = jdbc.query("select issuing_context,expires_at,stamps from scope_basis where token_hash=?",
                (rs,n) -> new Row(rs.getString(1), rs.getLong(2), rs.getString(3)), digest(handle));
        if (rows.isEmpty()) throw new InvalidBasis();
        Row row = rows.getFirst();
        if (!mapper.writeValueAsString(context()).equals(row.context()) || row.stamps().length() <= 64)
            throw new InvalidBasis();
        String json = row.stamps().substring(64);
        String expected = HexFormat.of().formatHex(tag(handle, row.context(), row.expiry(), json));
        if (!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                row.stamps().substring(0,64).getBytes(StandardCharsets.UTF_8))) throw new InvalidBasis();
        return new Basis(token, List.of(mapper.readValue(json, Stamp[].class)), Instant.ofEpochMilli(row.expiry()));
    }
}
