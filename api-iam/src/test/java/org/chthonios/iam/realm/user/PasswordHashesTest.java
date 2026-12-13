package org.chthonios.iam.realm.user;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHashesTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "{bcrypt}$2a$10$7hVuolZ56ZSJdRPRJEbrxeblduB/K9r/L7r.dl.XvNsKA6Fj/.XD6",
            "{bcrypt}$2b$12$7hVuolZ56ZSJdRPRJEbrxeblduB/K9r/L7r.dl.XvNsKA6Fj/.XD6",
            "{argon2}$argon2id$v=19$m=16384,t=2,p=1$yZrpcI+NtpYtkoUurD64UQ$ZxEsCSsU+LNX+9qkikpwJorDdRWoKQ6qecTIWj2A254",
            "{argon2@SpringSecurity_v5_8}$argon2id$v=19$m=16384,t=2,p=1$yZrpcI+NtpYtkoUurD64UQ$ZxEsCSsU+LNX+9qkikpwJorDdRWoKQ6qecTIWj2A254",
            "{scrypt}$100801$ztVcBBle/3Eogk3dvxfjgA==$tQVxkXwIrpRX7hvujFERcb1igbAeA4vZdeYykjcL3S0=",
            "{scrypt@SpringSecurity_v5_8}$100801$ztVcBBle/3Eogk3dvxfjgA==$tQVxkXwIrpRX7hvujFERcb1igbAeA4vZdeYykjcL3S0=",
            "{pbkdf2}7555378e598fbbba26f8661c35a52e0976c050c0832b38319ce9c8308a16ea18aa8dfb95ac521974",
            "{pbkdf2@SpringSecurity_v5_8}7fc7421ad7c02d98c48212c4b1a2f2a8c30d49e9358b2f21d10aefecc5cc31b698def9777c6f245be68cff34e49c8b05"})
    void acceptsARealHashForEachAllowedEncoding(String stored) {
        assertDoesNotThrow(() -> PasswordHashes.require("p", "user 'u'", stored));
    }

    @Test
    void acceptsWhatSpringProducesByDefault() {
        String stored = PasswordEncoderFactories.createDelegatingPasswordEncoder().encode("pw");
        assertDoesNotThrow(() -> PasswordHashes.require("p", "user 'u'", stored));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "plain", "", "{noop}hunter2", "{ldap}hunter2", "{ldap}{SSHA}hunter2", "{MD5}hunter2", "{SHA-256}hunter2",
            "{bcrypt}hunter2", "{bcrypt}$2a$10$short", "{scrypt}hunter2", "{argon2}hunter2", "{pbkdf2}hunter2",
            "{pbkdf2}zz55378e598fbbba26f8661c35a52e0976c050c0832b38319ce9c8308a16ea18aa8dfb95ac521974",
            "{nope}hunter2", "{bcrypt}"})
    void refusesPlainTextAndEncodingsThatAreNotHashes(String stored) {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> PasswordHashes.require("the.property", "user 'bob'", stored));
        assertTrue(e.getMessage().contains("the.property"), e.getMessage());
        assertTrue(e.getMessage().contains("user 'bob'"), e.getMessage());
        assertFalse(stored.length() > 8 && e.getMessage().contains(stored), e.getMessage());
        assertFalse(e.getMessage().contains("hunter2"), e.getMessage());
    }

    @Test
    void refusesNothing() {
        assertThrows(IllegalStateException.class, () -> PasswordHashes.require("p", "user 'u'", null));
    }
}
