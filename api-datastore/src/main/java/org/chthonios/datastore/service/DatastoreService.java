package org.chthonios.datastore.service;


import org.chthonios.encryption.service.EncryptionService;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.ObjectUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.chthonios.core.conf.Properties.DATASTORE_ITERATIONS_DEFAULT;
import static org.chthonios.core.conf.Properties.DATASTORE_NAMESPACE_DEFAULT;
import static org.chthonios.core.conf.Properties.DATASTORE_SEQUENCE_TYPE_DEFAULT;

/**
 * <p>The Datastore service provides bus access to basic key-value (map) persistance
 * operations, backed by SQL / JDBC tables in H2 and Postgres</p>
 *
 * @since 1.0.0
 */
@Component ()
public class DatastoreService {

    @Autowired @Qualifier("datastoreDatasource") DataSource datasource;

    @Autowired @Qualifier("datastoreJdbcTemplate") JdbcTemplate jdbcTemplate;
    @Autowired Map<String, String> reservedNamespaces;
    @Autowired EncryptionService encryptionService;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired NumericSequencer numericSequencer;
    @Autowired Base64Sequencer base64Sequencer;
    @Autowired
    Base48Sequencer base48Sequencer;

    @Autowired RandomMnemonicGenerator randomMnemonicGenerator;

    @Value(DATASTORE_ITERATIONS_DEFAULT) private String defaultIterations;
    @Value(DATASTORE_NAMESPACE_DEFAULT) private String defaultNamespace;
    @Value(DATASTORE_SEQUENCE_TYPE_DEFAULT) private String defaultSequenceType;

    /*
    ==============
    BLOB CONVERSION
    ==============
    */

    private static byte[] toBytes(Object value) {
        return value instanceof byte[] bytes ? bytes : String.valueOf(value).getBytes(StandardCharsets.UTF_8);
    }

    private static String fromBytes(Object data) throws java.sql.SQLException {
        if (data == null) {
            return "";
        }
        if (data instanceof java.sql.Blob blob) {
            data = blob.getBytes(1, (int) blob.length());
        }
        return new String((byte[]) data, StandardCharsets.UTF_8);
    }

    /*
    =================
    NAMESPACE METHODS
    =================
    */

    /**
     * Registers the credential digest on first use and verifies it on subsequent access. Empty
     * settings use the configured namespace and iteration count, with the resolved name as the default
     * passphrase and salt.
     *
     * @param namespace namespace supplied by the caller
     * @param passphrase passphrase used to access the namespace
     * @param salt salt used for the namespace digest
     * @param iterations digest iteration count in decimal form
     * @return the resolved namespace name
     * @throws Exception if the credentials are invalid or the digest cannot be computed or stored
     */
    private String reserveNamespace(String namespace, String passphrase, String salt, String iterations) throws Exception {
        String name = StringUtils.defaultIfEmpty(namespace, defaultNamespace);
        String secret = StringUtils.defaultIfEmpty(passphrase, name);
        String reserved = reservedNamespaces.get(name);
        if (StringUtils.isNotEmpty(reserved) && !reserved.equals(secret)) {
            throw new IllegalAccessException("Datastore namespace secret is invalid.");
        }

        int count = Integer.parseInt(StringUtils.defaultIfEmpty(iterations, defaultIterations));
        String digest = encryptionService.digest(StringUtils.defaultIfEmpty(salt, name), count, secret);
        List<String> digests = jdbcTemplate.queryForList("select digest from namespace_digest where namespace = ?", String.class, name);
        if (digests.isEmpty()) {
            jdbcTemplate.update("insert into namespace_digest (Namespace, Digest) values (?,?)", name, digest);
        } else if (!digest.equals(digests.get(0))) {
            throw new IllegalAccessException("Datastore namespace secret is invalid.");
        }
        return name;
    }

    /*
    ===========
    MAP METHODS
    ===========
    */

    /**
     * Returns all key-value pairs in the given namespace as a {@link Map}.
     *
     * @param namespace  the datastore namespace to read
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations as a string (defaults applied if blank)
     * @return a map of all key-value pairs stored under the namespace; empty if none exist
     * @throws Exception if namespace access is denied or a database error occurs
     */
    public Map <String,Object>  map (String namespace, String passphrase, String salt, String iterations) throws Exception {
        namespace = reserveNamespace(namespace, passphrase, salt, iterations);

        List<Map<String,Object>> rows = jdbcTemplate.queryForList("select id, data from namespace_datastore where Namespace = ?",namespace);
        Map <String,Object> result = new HashMap<String,Object>();
        for (Map<String,Object> row : rows) {
            result.put((String)row.get("id"), fromBytes(row.get("data")));
        }
        return result;
    }

    /**
     * Stores (or updates) a value under the given namespace and key.
     *
     * @param namespace  the datastore namespace
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations as a string
     * @param key        the key under which the value will be stored; must not be blank
     * @param value      the value to store; must not be blank
     * @throws Exception if the key or value is blank, namespace access is denied, or a database error occurs
     */
    @Transactional
    public void put(String namespace, String passphrase, String salt, String iterations, String key, Object value) throws Exception {
        if (StringUtils.isEmpty(key)) {
            throw new IllegalStateException("Datastore key is empty or null.");
        }
        if (ObjectUtils.isEmpty(value)) {
            throw new IllegalStateException("Datastore value is empty or null.");
        }
        namespace = reserveNamespace(namespace, passphrase, salt, iterations);

        // Data is BLOB (H2) / BYTEA (Postgres): always bind byte[]; Postgres will not coerce varchar to bytea.
        byte[] data = toBytes(value);
        if (StringUtils.isNotEmpty(get(namespace,passphrase,salt,iterations,key))) {
             jdbcTemplate.update("update namespace_datastore set Data=? where Namespace=? and Id=?",data,namespace,key);
        } else {
            jdbcTemplate.update("insert into namespace_datastore (Namespace, Id, Data) values (?,?,?)",namespace,key,data);
        }

    }

    /**
     * Retrieves the value stored under the given namespace and key.
     *
     * @param namespace  the datastore namespace
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations as a string
     * @param key        the key whose value will be retrieved; must not be blank
     * @return the stored value, or an empty string if the key does not exist
     * @throws Exception if the key is blank, namespace access is denied, or a database error occurs
     */
    public String get(String namespace, String passphrase, String salt, String iterations, String key) throws Exception {
        if (StringUtils.isEmpty(key)) {
            throw new IllegalStateException("Datastore key is empty or null.");
        }
        namespace = reserveNamespace(namespace, passphrase, salt, iterations);
        List<Map<String,Object>> rows = jdbcTemplate.queryForList("select data from namespace_datastore where Namespace = ? and Id = ?",namespace,key);

        if (rows.size() == 0) {
            return "";
        }
       return fromBytes(rows.get(0).get("data"));
    }

    /**
     * Removes and returns the value stored under the given namespace and key.
     *
     * @param namespace  the datastore namespace
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations as a string
     * @param key        the key of the entry to remove
     * @return the value that was removed, or an empty string if the key did not exist
     * @throws Exception if namespace access is denied or a database error occurs
     */
    public String remove(String namespace, String passphrase, String salt, String iterations, String key) throws Exception {
        namespace = reserveNamespace(namespace, passphrase, salt, iterations);

        String result = get(namespace,passphrase,salt,iterations,key);
        jdbcTemplate.update("delete from namespace_datastore where Namespace = ? and Id = ?",namespace,key);
        return result;
    }

    /**
     * Clears all key-value pairs and sequence state from the given namespace.
     *
     * @param namespace  the datastore namespace to clear
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations as a string
     * @throws Exception if namespace access is denied or a database error occurs
     */
    @Transactional
    public void clear(String namespace, String passphrase, String salt, String iterations) throws Exception {
        namespace = reserveNamespace(namespace, passphrase, salt, iterations);

        jdbcTemplate.update("delete from namespace_datastore where Namespace = ?",namespace);
        jdbcTemplate.update("delete from namespace_sequence where Namespace = ?",namespace);
    }

    /**
     * Increments and persists the sequence for the given namespace and type, returning the new sequence value.
     * If {@code mnemonic} is {@code "true"}, prepends a two-word mnemonic word-pair to the result.
     *
     * @param namespace  the datastore namespace that owns the sequence
     * @param passphrase the passphrase used to authenticate access to the namespace
     * @param salt       the salt for the passphrase digest
     * @param iterations the number of digest iterations as a string
     * @param type       the sequence type: {@code numeric}, {@code base64}, or {@code base48}
     * @param mnemonic   {@code "true"} to prepend a mnemonic word-pair to the result
     * @param random     {@code true} to randomise the mnemonic rather than deriving it from the sequence value
     * @return the next sequence value, optionally prefixed with a mnemonic
     * @throws Exception if namespace access is denied, the type is unrecognised, or a database error occurs
     */
    @Transactional
    public String increment (String namespace, String passphrase, String salt, String iterations, String type, String mnemonic, boolean random) throws Exception {
        namespace = reserveNamespace(namespace, passphrase, salt, iterations);

        type = StringUtils.defaultIfEmpty(type, defaultSequenceType);
        List<Map<String,Object>> rows = jdbcTemplate.queryForList("select data from namespace_sequence where Namespace = ? and Type = ?",namespace,type);
        String seq = "";
        if (rows.size() > 0) {
            seq = (String)rows.get(0).get("data");
        }
        switch (type) {
            case "numeric" :
                seq = numericSequencer.increment(seq);
                break;
            case "base64" :
                seq = base64Sequencer.increment(seq);
                break;
            case "base54","base48" :
                seq = base48Sequencer.increment(seq);
                break;
            default:
                throw new IllegalStateException("Header x-chth-datastore-sequence-type value ("+type+") not one of [numeric|base64|base48]");
        }
        if (rows.size() > 0) {
            jdbcTemplate.update("update namespace_sequence set Data = ? where Namespace=? and Type=?",seq,namespace,type);
        } else {
            jdbcTemplate.update("insert into namespace_sequence (Namespace, Type, Data) values (?,?,?)",namespace,type,seq);
        }
        if (StringUtils.isNotEmpty(mnemonic) && "true".equalsIgnoreCase(mnemonic)) {
            if (random){
                seq = String.format("%s-%s", randomMnemonicGenerator.generate(), seq);
            } else {
                seq = String.format("%s-%s", randomMnemonicGenerator.generate(seq), seq);
            }
        }

        return seq;

    }
    /**
     * Returns a two-word mnemonic, optionally deterministic when a salt is provided.
     *
     * @param salt an optional salt to produce a deterministic mnemonic; when {@code null} or blank,
     *             the mnemonic is generated randomly
     * @return a two-word hyphen-separated mnemonic string (e.g. {@code happy-tiger})
     * @throws Exception if mnemonic generation fails
     */
    public String mnemonic (String salt) throws Exception {
        return StringUtils.isEmpty(salt) ? randomMnemonicGenerator.generate() : randomMnemonicGenerator.generate(salt);
    }

    /**
     * Returns a random two-word mnemonic with no salt.
     *
     * @return a randomly generated two-word hyphen-separated mnemonic string
     * @throws Exception if mnemonic generation fails
     */
    public String mnemonic () throws Exception {
        return mnemonic(null);
    }
}
