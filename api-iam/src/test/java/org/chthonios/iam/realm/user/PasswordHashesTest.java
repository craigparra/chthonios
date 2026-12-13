package org.chthonios.iam.realm.user;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.crypto.scrypt.SCryptPasswordEncoder;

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

    static Stream<String> unusableValues() {
        String salt = "yZrpcI+NtpYtkoUurD64UQ$ZxEsCSsU+LNX+9qkikpwJorDdRWoKQ6qecTIWj2A254";
        return Stream.of("{noop}x", "{ldap}x", "{bcrypt}x", "plain", "", "  ", "{nope}x",
                "{argon2}$argon2id$v=19$m=16,t=0,p=1$" + salt,
                "{argon2}$argon2id$v=19$m=16,t=1,p=0$" + salt,
                "{argon2}$argon2id$v=7$m=16,t=1,p=1$" + salt);
    }

    @ParameterizedTest
    @MethodSource("unusableValues")
    void anUnusableStoredValueNeverMatchesAndNeverThrows(String stored) {
        assertFalse(PasswordHashes.matches("x", stored));
        assertFalse(PasswordHashes.matches("hunter2", stored));
    }

    @Test
    void nothingMatchesANullStoredValueOrABlankPassword() {
        String stored = new BCryptPasswordEncoder().encode("pw");
        assertFalse(PasswordHashes.matches("pw", null));
        assertFalse(PasswordHashes.matches(null, "{bcrypt}" + stored));
        assertFalse(PasswordHashes.matches("", "{bcrypt}" + stored));
        assertFalse(PasswordHashes.matches("  ", "{bcrypt}" + stored));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"bcrypt", "argon2", "argon2@SpringSecurity_v5_8", "scrypt",
            "scrypt@SpringSecurity_v5_8", "pbkdf2", "pbkdf2@SpringSecurity_v5_8"})
    void aRealHashForEachAllowedEncodingMatchesOnlyItsPassword(String id) {
        String encoded = switch (id) {
            case "bcrypt" -> new BCryptPasswordEncoder().encode("pw");
            case "argon2" -> Argon2PasswordEncoder.defaultsForSpringSecurity_v5_2().encode("pw");
            case "argon2@SpringSecurity_v5_8" -> Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode("pw");
            case "scrypt" -> SCryptPasswordEncoder.defaultsForSpringSecurity_v4_1().encode("pw");
            case "scrypt@SpringSecurity_v5_8" -> SCryptPasswordEncoder.defaultsForSpringSecurity_v5_8().encode("pw");
            case "pbkdf2" -> Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_5().encode("pw");
            default -> Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8().encode("pw");
        };
        String stored = "{" + id + "}" + encoded;
        assertTrue(PasswordHashes.matches("pw", stored));
        assertFalse(PasswordHashes.matches("other", stored));
    }
}
