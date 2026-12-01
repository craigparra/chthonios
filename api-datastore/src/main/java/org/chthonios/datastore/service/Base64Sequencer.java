package org.chthonios.datastore.service;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * <p>Implements application based base64 sequences</p>
 *
 * @since 1.0.0
 */

@Component ()
public class Base64Sequencer extends AbstractSequencer {

    @Override
    /** {@inheritDoc} */
    public Map<String,String> map () {
        Map<String,String> map = new HashMap<>();
        map.put("a","b");
        map.put("b","c");
        map.put("c","d");
        map.put("d","e");
        map.put("e","f");
        map.put("f","g");
        map.put("g","h");
        map.put("h","i");
        map.put("i","j");
        map.put("j","j");
        map.put("j","k");
        map.put("k","l");
        map.put("l","m");
        map.put("m","n");
        map.put("n","o");
        map.put("o","p");
        map.put("p","q");
        map.put("q","r");
        map.put("r","s");
        map.put("s","t");
        map.put("t","u");
        map.put("u","v");
        map.put("v","w");
        map.put("w","x");
        map.put("x","y");
        map.put("y","z");
        map.put("z","A");
        map.put("A","B");
        map.put("B","C");
        map.put("C","D");
        map.put("D","E");
        map.put("E","F");
        map.put("F","G");
        map.put("G","H");
        map.put("H","I");
        map.put("I","J");
        map.put("J","K");
        map.put("K","L");
        map.put("L","M");
        map.put("M","N");
        map.put("N","O");
        map.put("O","P");
        map.put("P","Q");
        map.put("Q","R");
        map.put("R","S");
        map.put("S","T");
        map.put("T","U");
        map.put("U","V");
        map.put("V","W");
        map.put("W","X");
        map.put("X","Y");
        map.put("Y","Z");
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
        map.put("9","+");
        map.put("+","/");
        map.put("/","a");
         return map;
    }

    @Override
    /** {@inheritDoc} */
    public char zero() {
        return 'a';
    }

    @Override
    /** {@inheritDoc} */
    public char first() {
        return 'b';
    }

    @Override
    /** {@inheritDoc} */
    public  char last() {
        return '/';
    }
}

