package org.chthonios.datastore.service;

import tools.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * Generates two-word mnemonic strings by randomly (or deterministically) selecting an adjective
 * and a noun from JSON word-list resources ({@code mnemonic-adjectives.json} and
 * {@code mnemonic-nouns.json}).
 *
 * <p>When a salt is supplied, a seeded {@link java.security.SecureRandom} instance is used to
 * produce deterministic, reproducible word selections for the same salt value.</p>
 *
 * @since 1.0.0
 */
@Component ()
public class RandomMnemonicGenerator  {

    @Value("classpath:mnemonic-nouns.json")
    Resource nounsFile;


    @Value("classpath:mnemonic-adjectives.json")
    Resource adjectivesFile;

    String[] nouns;
    String[] adjectives;

    private final ObjectMapper objectMapper;

    public RandomMnemonicGenerator(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * Initialises the adjective and noun arrays by deserialising the classpath JSON word-list resources.
     *
     * @throws Exception if either word-list resource cannot be read or parsed
     */
    @PostConstruct
    public void init() throws Exception {
        this.nouns = objectMapper.readValue(nounsFile.getContentAsString(StandardCharsets.UTF_8), String[].class);
        this.adjectives = objectMapper.readValue(adjectivesFile.getContentAsString(StandardCharsets.UTF_8), String[].class);
    }

    /**
     * Generates a random two-word mnemonic by selecting an adjective and a noun at random.
     *
     * @return a lower-case hyphen-separated mnemonic string (e.g. {@code happy-tiger})
     */
    public String generate() {
        var in = (int) (Math.random() * 500);
        var ia = (int) (Math.random() * 700);
        var mnemonic = String.format("%s-%s",adjectives[ia], nouns[in]).toLowerCase().replace(" ", "-");
        return mnemonic;
    }

    /**
     * Generates a deterministic two-word mnemonic derived from the given salt.
     *
     * @param salt the seed value used to produce a reproducible mnemonic for the same input
     * @return a lower-case hyphen-separated mnemonic string derived from the salt
     * @throws Exception if the seeded random number generator cannot be initialised
     */
    public String generate(String salt) throws Exception {
        var in = (int) (generateSaltedRandom(salt) * 500);
        var ia = (int) (generateSaltedRandom(salt) * 700);
        var mnemonic = String.format("%s-%s",adjectives[ia], nouns[in]).toLowerCase().replace(" ", "-");
        return mnemonic;
    }

    /**
     * Returns a random integer in the range {@code [0, bound)} seeded with the given salt.
     *
     * @param bound the upper bound (exclusive) of the generated integer
     * @param salt  the seed value for the random number generator
     * @return a deterministic integer in the range {@code [0, bound)}
     * @throws Exception if the seeded random number generator cannot be initialised
     */
    public int generateSaltedRandomInt(int bound, String salt) throws Exception {
        var sr = getSecureRandom();
        sr.setSeed(salt.getBytes());
        return sr.nextInt(bound);
    }

    /**
     * Returns a random {@code double} in the range {@code [0.0, 1.0)} seeded with the given salt.
     *
     * @param salt the seed value for the random number generator
     * @return a deterministic double in the range {@code [0.0, 1.0)}
     * @throws Exception if the seeded random number generator cannot be initialised
     */
    public double generateSaltedRandom(String salt) throws Exception {
        var sr = getSecureRandom();
        sr.setSeed(salt.getBytes());
        return sr.nextDouble();
    }
    /**
     * Returns a {@link SecureRandom} instance using the default {@code SHA1PRNG} algorithm.
     *
     * @return a new {@link SecureRandom} instance
     * @throws Exception if the algorithm is not available on the current JVM
     */
    public SecureRandom getSecureRandom() throws Exception {
        // Usual default is NativePRNG
        return  getSecureRandom("SHA1PRNG");
    }

    /**
     * Returns a {@link SecureRandom} instance using the specified algorithm.
     *
     * @param algorithm the name of the random number generation algorithm (e.g. {@code SHA1PRNG})
     * @return a new {@link SecureRandom} instance using the specified algorithm
     * @throws Exception if the specified algorithm is not available on the current JVM
     */
    public SecureRandom getSecureRandom(String algorithm) throws Exception {
        // Usual default is NativePRNG
        return SecureRandom.getInstance(algorithm);
    }
}

