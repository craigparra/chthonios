package org.chthonios.iac.service.scope;

import java.security.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** Random handles shared across replicas. The private record is useful only
 * with the original verified basis, principal, query and access snapshot. */
record ScopeCursor(String lastScanned, boolean omitted) {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final HexFormat HEX = HexFormat.of();
    private static final ObjectMapper JSON = new ObjectMapper();

    private static String hash(byte[] key) throws GeneralSecurityException {
        return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(key));
    }

    private byte[] tag(byte[] key, Basis basis, Address scope, int limit, AccessFingerprint access)
            throws GeneralSecurityException {
        var mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(JSON.writeValueAsBytes(List.of("scope-page-v1", basis.token(), scope, limit, access, this)));
    }

    /**
     * Continues a listing from a page token, or starts one. Fails when the basis, scope, page size or access differs.
     */
    static ScopeCursor resume(JdbcTemplate jdbc, Optional<String> handle, Basis basis, Address scope,
                              int limit, AccessFingerprint access) throws Exception {
        if (handle.isEmpty()) return new ScopeCursor("", false);
        if (!handle.get().matches("[0-9a-f]{64}")) throw new RestartTraversal();
        var key = HEX.parseHex(handle.get());
        record Row(ScopeCursor position, String signature) {}
        var rows = jdbc.query("""
                select last_scanned, omitted, signature from scope_cursor where handle_hash=? and expires_at=?
                """, (rs, n) -> new Row(new ScopeCursor(rs.getString(1), rs.getBoolean(2)), rs.getString(3)),
                hash(key), basis.expiresAt().toEpochMilli());
        if (rows.isEmpty()) throw new RestartTraversal();
        var row = rows.getFirst();
        if (!MessageDigest.isEqual(HEX.parseHex(row.signature()), row.position().tag(key, basis, scope, limit, access)))
            throw new RestartTraversal();
        return row.position();
    }

    /** Stores the position of a listing and returns its page token. It also removes expired tokens. */
    String issue(JdbcTemplate jdbc, Basis basis, Address scope, int limit, AccessFingerprint access)
            throws GeneralSecurityException {
        jdbc.update("""
                delete from scope_cursor where handle_hash in (
                    select handle_hash from scope_cursor where expires_at<=? order by expires_at limit ?
                )
                """, System.currentTimeMillis(), limit);
        var key = new byte[32];
        RANDOM.nextBytes(key);
        jdbc.update("insert into scope_cursor(handle_hash,expires_at,last_scanned,omitted,signature) values(?,?,?,?,?)",
                hash(key), basis.expiresAt().toEpochMilli(), lastScanned, omitted, HEX.formatHex(tag(key,basis,scope,limit,access)));
        return HEX.formatHex(key);
    }
}
