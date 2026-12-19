# Write a provider

How to add a message provider, for an existing transport or a new one.

## Register it

Depend on `spi-message` and publish Spring beans for `MessageTransport<T>` and `MessageProviderFactory<T>` through an
auto-configuration listed in
`META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`. A factory declares its transport,
provider type, typed extensions and supported attribute class.

## Send

Keep transport resolution and provider preparation free of external effects.
Use `IllegalArgumentException` for invalid caller fields. Each prepared
`Delivery.execute()` should make one bounded attempt. Pass correlation
explicitly and return only public logical labels and safe references.
Never put actual recipients or credentials in those fields, even if they
meet the identifier syntax.

## Example: another chat provider

To add a provider for an existing transport, follow
[SlackConfiguration](../../spi-message-provider-slack/src/main/java/org/chthonios/message/provider/slack/SlackConfiguration.java).
For example, return a `MessageProviderFactory<InstantMessage>` of type `team-chat` from an auto-configuration bean in
a new library depending on `spi-message-transport-im`. List that configuration class in the library's Spring imports
file, add the library to the gateway classpath and configure `transports.im.providers.support.type=team-chat` under
`chthonios.service.message`, along with the factory's adapter settings. After restart select it with
`x-chth-message-im-providers: support`.
