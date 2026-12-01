package org.chthonios.datastore.service;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * <p>Implements application based numeric sequences</p>
 *
 * @since 1.0.0
 */
@Component ()
public class NumericSequencer extends AbstractSequencer {
    @Override
    /** {@inheritDoc} */
    public Map<String,String> map () {
        Map<String,String> map = new HashMap<>();
        map.put("0","1");
        map.put("1","2");
        map.put("2","3");
        map.put("3","4");
        map.put("4","5");
        map.put("5","6");
        map.put("6","7");
        map.put("7","8");
        map.put("8","9");
        map.put("9","0");
        return map;
    }

    @Override
    /** {@inheritDoc} */
    public char zero() {
        return '0';
    }

    @Override
    /** {@inheritDoc} */
    public char first() {
        return '1';
    }

    @Override
    /** {@inheritDoc} */
    public char last() {
        return '9';
    }
}

