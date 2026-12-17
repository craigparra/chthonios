package org.chthonios.message.resolve;

import org.chthonios.message.conf.MessageCatalog.Binding;
import org.chthonios.message.spi.MessageContext;
import org.chthonios.message.spi.ProviderContext;

/** A selected binding and its two isolated inputs, ready for pure preparation. */
public record ResolvedBranch<T>(String transport, String instance, Binding<T> binding,
                                MessageContext message, ProviderContext provider) {}
