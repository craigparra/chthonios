package org.chthonios.cache.conf;

import com.hazelcast.config.Config;
import com.hazelcast.config.JoinConfig;
import com.hazelcast.config.NetworkConfig;
import com.hazelcast.core.Hazelcast;
import com.hazelcast.core.HazelcastInstance;

/**
 * Creates Hazelcast members that are private to this JVM.
 *
 * <p>A member never joins another (every discovery mechanism is off) and listens only on loopback, on an
 * ephemeral port the OS picks, so no other host can reach it. Code in this JVM uses the
 * {@link HazelcastInstance} directly and never needs the port.</p>
 *
 * @since 1.0.0
 */
public final class LoopbackHazelcast {

    /** The only address a member listens on. */
    public static final String LOOPBACK = "127.0.0.1";

    private LoopbackHazelcast() {
    }

    /**
     * Returns the configuration of a single, loopback-only member.
     *
     * @param clusterName the member's cluster name
     * @return a configuration with discovery off, bound to {@value #LOOPBACK} on an ephemeral port
     */
    public static Config config(String clusterName) {
        Config config = new Config();
        config.setClusterName(clusterName);
        // Bind the listening socket to the interface below only, not to every address (the default).
        config.setProperty("hazelcast.socket.bind.any", "false");

        NetworkConfig network = config.getNetworkConfig();
        // 0 lets the OS pick any free ephemeral port.
        network.setPort(0);
        network.setPortAutoIncrement(false);

        // Bind strictly to loopback so the member isn't reachable from other hosts.
        network.getInterfaces()
                .setEnabled(true)
                .addInterface(LOOPBACK);

        // Switch off every cluster discovery mechanism.
        JoinConfig join = network.getJoin();
        join.getAutoDetectionConfig().setEnabled(false);
        join.getMulticastConfig().setEnabled(false);
        join.getTcpIpConfig().setEnabled(false);
        return config;
    }

    /**
     * Starts a single, loopback-only member.
     *
     * @param clusterName the member's cluster name
     * @return the started member
     */
    public static HazelcastInstance newInstance(String clusterName) {
        return Hazelcast.newHazelcastInstance(config(clusterName));
    }
}
