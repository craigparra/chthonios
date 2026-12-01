package org.chthonios.datastore.service;

import org.apache.commons.lang3.StringUtils;

import java.util.Map;
/**
 * <p>Abstract base class for application-level (non-database) incrementing sequences.</p>
 *
 * <p>Subclasses define the character alphabet by implementing {@link #map()}, {@link #zero()},
 * {@link #first()}, and {@link #last()}.  The {@link #increment(String)} algorithm carries
 * over into higher-order positions in the same way as numeric addition, using the character
 * map to step each position forward.</p>
 *
 * @since 1.0.0
 */
public abstract class AbstractSequencer {

    /**
     * Returns the next sequence value after {@code previous}.
     *
     * <p>If {@code previous} is blank, returns the {@link #zero()} character as the initial value.
     * If incrementing would overflow the last position and the sequence has reached its ceiling,
     * an empty string is returned to signal wrap-around.</p>
     *
     * @param previous the current sequence value; may be blank to start the sequence
     * @return the next sequence value, or an empty string on overflow
     */
    public String increment(String previous) {
        if (StringUtils.isEmpty(previous)) {
            return  String.valueOf(zero());
        }

        String lastChar = previous.substring(previous.length()-1);
        if (lastChar.equals(last())){
            return "";
        }

        char[] arr = previous.toCharArray();
        int idx = arr.length-1;
        while (idx >=0 ) {
            if(arr[idx] == last()){
                arr[idx] = zero();
                if (idx == 0) {
                    arr = (String.valueOf(first())+String.valueOf(arr)).toCharArray();
                }
            } else {
                arr[idx] = next(arr[idx]);
                break;
            }
            idx = idx - 1;
        }
        return new String(arr);
    }

    /**
     * Returns the character that follows {@code previous} in the sequence alphabet.
     *
     * @param previous the current character position
     * @return the successor character, or {@link #zero()} if {@code previous} is not in the map
     */
    public char next( char previous) {
        return  map().get(String.valueOf(previous)) != null ? map().get(String.valueOf(previous)).charAt(0) : zero();
    }

    /**
     * Returns the full character successor map for this sequence alphabet.
     * Each entry maps a character to its successor in the sequence.
     *
     * @return an unmodifiable mapping of character string keys to their successor character strings
     */
    public abstract Map<String,String> map ();

    /**
     * Returns the zero (initial) character of this sequence alphabet.
     *
     * @return the character used to start a new sequence position
     */
    public abstract char zero ();

    /**
     * Returns the first carry character used when incrementing past the last position.
     *
     * @return the character prepended when a carry-over occurs at position zero
     */
    public abstract char first ();

    /**
     * Returns the last character of this sequence alphabet, at which a carry-over is triggered.
     *
     * @return the highest character in the sequence; reaching this triggers incrementing the next position
     */
    public abstract char last ();
}

/*

    String increment(String previous) {
        if (!previous) {
            return new String(zero())
        }

        String lastChar = previous.substring(previous.length()-1)
        if (lastChar.equals(last())){
            return
        }

        def arr = previous.toCharArray()
        def idx = arr.size()-1
        while (idx >=0 ) {
            if(arr[idx] == last()){
                arr[idx] = zero()
                if (idx == 0) {
                    arr = [first(), *arr] as char[]
                }
            } else {
                arr[idx] = next(arr[idx])
                break;
            }
            idx = idx - 1
        }
        return new String(arr)
    }

    char next( char previous) {
        return map()[previous.toString()]
    }

    abstract Map<String,String> map ()
    abstract char zero ()
    abstract char first ()
    abstract char last ()
 */
