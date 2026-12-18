package org.chthonios.datastore.service;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every mnemonic must be usable as a resource name, so every word in both lists must be too.
 */
class RandomMnemonicGeneratorTest {

    /** The resource name pattern IAC validates {@code metadata.name} against. */
    private static final Pattern NAME = Pattern.compile("^[a-zA-Z0-9]([-a-zA-Z0-9]*[a-zA-Z0-9])?$");

    @Test
    void everyWordMakesAValidResourceName() throws Exception {
        var generator = new RandomMnemonicGenerator(JsonMapper.builder().build());
        generator.nounsFile = new ClassPathResource("mnemonic-nouns.json");
        generator.adjectivesFile = new ClassPathResource("mnemonic-adjectives.json");
        generator.init();

        var invalid = new ArrayList<String>();
        for (var words : new String[][]{generator.nouns, generator.adjectives}) {
            for (var word : words) {
                var name = word.toLowerCase().replace(" ", "-");
                if (!NAME.matcher(name).matches()) {
                    invalid.add(word);
                }
            }
        }

        assertEquals(500, generator.nouns.length);
        assertEquals(700, generator.adjectives.length);
        assertEquals(new ArrayList<String>(), invalid);
    }
}
