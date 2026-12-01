package org.chthonios.datastore.service;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * <p>Implements application based "48" char sequences
 * (excluding vowels, y &amp; special chars) to avoid "word-forms"</p>
 *
 * @since 1.0.0
 */

@Component ()
public class Base48Sequencer extends AbstractSequencer {

    /** {@inheritDoc} */
    @Override
    public Map<String,String> map () {
        Map<String,String> map = new HashMap<>();
        map.put("b","c");
        map.put("c","d");
        map.put("d","f");
        map.put("f","g");
        map.put("g","h");
        map.put("h","j");
        map.put("j","k");
        map.put("k","l");
        map.put("l","m");
        map.put("m","n");
        map.put("n","p");
        map.put("p","q");
        map.put("q","r");
        map.put("r","s");
        map.put("s","t");
        map.put("t","v");
        map.put("v","w");
        map.put("w","x");
        map.put("x","Z");
        map.put("z","B");
        map.put("B","C");
        map.put("C","D");
        map.put("D","F");
        map.put("F","G");
        map.put("G","H");
        map.put("H","J");
        map.put("J","K");
        map.put("K","L");
        map.put("L","M");
        map.put("M","N");
        map.put("N","P");
        map.put("P","Q");
        map.put("Q","R");
        map.put("R","S");
        map.put("S","T");
        map.put("T","V");
        map.put("V","W");
        map.put("W","X");
        map.put("X","Z");
        map.put("Z","0");
        map.put("0","1");
        map.put("1","2");
        map.put("2","3");
        map.put("3","4");
        map.put("4","5");
        map.put("5","6");
        map.put("6","7");
        map.put("7","8");
        map.put("8","9");
        map.put("9","b");
        return map;
    }

    @Override
    /** {@inheritDoc} */
    public char zero() {
        return 'b';
    }

    @Override
    /** {@inheritDoc} */
    public char first() {
        return 'c';
    }

    @Override
    /** {@inheritDoc} */
    public char last() {
        return '9';
    }
}

