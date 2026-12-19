package org.chthonios.inbox.stream;

import org.chthonios.inbox.store.InboxKey;
import org.chthonios.inbox.store.InboxStore;
import org.chthonios.inbox.stream.InboxFeed.InvalidCursor;
import org.chthonios.inbox.stream.InboxFeed.ResetRequired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

/** A random marker identifies one immutable position. Neither the sequence nor identities go on the wire. */
@Component
public final class InboxCursor {
    private static final byte VERSION = 1;
    private static final int HEADER = 1 + 16;
    private static final int TAG = 32;
    private static final String ALGORITHM = "HmacSHA256";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private final InboxStore store;
    private final SecretKeySpec secret;

    /** Creates the cursor encoder from its signing key. Without a key, streams are unavailable. */
    public InboxCursor(InboxStore store, @Value("${chthonios.service.inbox.stream.cursor-key:}") String key) {
        this.store = store;
        this.secret = parse(key);
    }

    private static SecretKeySpec parse(String key) {
        try {
            byte[] bytes = Base64.getDecoder().decode(key);
            return bytes.length < TAG ? null : new SecretKeySpec(bytes, ALGORITHM);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    /** Fails when no signing key is configured. */
    void requireAvailable() {
        if (secret == null) throw new InboxFeed.Unavailable();
    }

    /** Returns a cursor for a position. Fails when the position can no longer be replayed. */
    public String encode(InboxKey key, String viewer, long sequence) {
        requireAvailable();
        var position = store.current(key);
        if (sequence < 0 || sequence > position.highWater()) throw new InvalidCursor();
        if (sequence < position.replayFloor()) throw new ResetRequired();
        UUID marker = sequence == position.replayFloor() ? position.floorMarker() :
                sequence == position.highWater() ? position.highMarker() :
                        store.marker(key, sequence).orElseThrow(ResetRequired::new);
        return sign(key, viewer, marker);
    }

    /** Signs a cursor for one inbox, viewer and event. */
    String sign(InboxKey key, String viewer, UUID marker) {
        requireAvailable();
        var token = ByteBuffer.allocate(HEADER + TAG);
        token.put(VERSION).putLong(marker.getMostSignificantBits()).putLong(marker.getLeastSignificantBits());
        token.put(tag(key, viewer, token.array()));
        return ENCODER.encodeToString(token.array());
    }

    /** Returns the position of a cursor. Fails when it is invalid or can no longer be replayed. */
    public long decode(String cursor, InboxKey key, String viewer) {
        UUID marker = verify(cursor, key, viewer);
        var lookup = store.lookup(key, marker).orElseThrow(ResetRequired::new);
        if (lookup.sequence() == null || lookup.sequence() < lookup.floor()) throw new ResetRequired();
        if (lookup.sequence() > lookup.highWater()) throw new InvalidCursor();
        return lookup.sequence();
    }

    /** Checks a cursor's signature, inbox and viewer, and returns its event marker. */
    UUID verify(String cursor, InboxKey key, String viewer) {
        requireAvailable();
        if (cursor == null || cursor.length() != 66) throw new InvalidCursor();
        byte[] bytes;
        try {
            bytes = Base64.getUrlDecoder().decode(cursor);
        } catch (IllegalArgumentException invalid) {
            throw new InvalidCursor();
        }
        if (bytes.length != HEADER + TAG || !ENCODER.encodeToString(bytes).equals(cursor)) throw new InvalidCursor();
        var token = ByteBuffer.wrap(bytes);
        if (token.get() != VERSION) throw new InvalidCursor();
        var marker = new UUID(token.getLong(), token.getLong());
        byte[] signature = new byte[TAG];
        token.get(signature);
        if (!MessageDigest.isEqual(tag(key, viewer, bytes), signature)) throw new InvalidCursor();
        return marker;
    }

    private byte[] tag(InboxKey key, String viewer, byte[] bytes) {
        if (viewer == null || viewer.isBlank()) throw new InvalidCursor();
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(secret);
            mac.update(bytes, 0, HEADER);
            for (String field : new String[]{key.realm(), key.kind().name(), key.name(), viewer}) {
                var value = field.getBytes(UTF_8);
                mac.update(ByteBuffer.allocate(Integer.BYTES).putInt(value.length).array());
                mac.update(value);
            }
            return mac.doFinal();
        } catch (GeneralSecurityException failure) {
            throw new InboxFeed.Unavailable();
        }
    }
}
