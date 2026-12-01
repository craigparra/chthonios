package org.chthonios.datastore.service;

import org.chthonios.datastore.sdk.Datastore;
import org.apache.camel.spi.IdempotentRepository;
import org.apache.camel.support.service.ServiceSupport;
import org.apache.camel.util.ObjectHelper;

/**
 * <p>Apache Camel {@link IdempotentRepository}. implementation, using the Datastore</p>
 *
 * @since 1.0.0
 */
public class DatastoreIdempotentRepository extends ServiceSupport implements IdempotentRepository {

    private final Datastore datastore;
    private final String repositoryName;
    private final String salt;
    private final String iterations;


    public DatastoreIdempotentRepository(Datastore datastore, String repositoryName, String salt, String iterations) {
        this.datastore = datastore;
        this.repositoryName = repositoryName;
        this.salt = salt;
        this.iterations = iterations;
    }


    @Override
    protected void doStart() throws Exception {
        ObjectHelper.notNull(datastore, "datastore");
    }

    @Override
    protected void doStop() throws Exception {
    }

    @Override
    public boolean add(String key) {
        if (contains(key)) {
            return false;
        }
        ObjectHelper.notNull(datastore, "key");
        try {
            return key.equals(datastore.put(repositoryName,salt, salt,iterations, key, key).getBody());
        } catch ( Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public boolean confirm(String key) {
        ObjectHelper.notNull(datastore, "key");
        return true;
    }

    @Override
    public boolean contains(String key) {
        ObjectHelper.notNull(datastore, "key");
        try {
                return key.equals(this.datastore.get(repositoryName,salt, salt,iterations, key).getBody());
        } catch ( Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public boolean remove(String key) {
        ObjectHelper.notNull(datastore, "key");
        try {
                return key.equals(datastore.remove(repositoryName,salt, salt,iterations, key).getBody());
        } catch ( Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void clear() {
        try {
            datastore.clear(repositoryName,salt, salt,iterations);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

}
