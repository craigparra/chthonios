/**
 * Resource event watcher infrastructure for the Chthonios IAC service.
 *
 * <p>Provides abstract base classes and the {@link org.chthonios.iac.bus.watcher.ResourceEventWatcher}
 * interface that define the Apache Camel route wiring, event filtering, and dispatch logic for
 * IAC resource events consumed from the JMS event topic. Leader-elected watchers extend
 * {@link org.chthonios.iac.bus.watcher.AbstractLeaderElectedResourceEventWatcher} to
 * ensure only one node in a cluster processes each event.</p>
 *
 * @since 1.0.0
 */
package org.chthonios.iac.bus.watcher;
