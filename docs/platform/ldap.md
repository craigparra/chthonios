# LDAP adapter

`bus-ldap` searches and updates an LDAP directory or Active Directory. Other modules call it through the `Ldap` class in
`org.chthonios.ldap.sdk`. It has no public HTTP API.

## Search

Add `bus-ldap` to your module and inject the client.

```java
@Autowired Ldap ldap;

LdapUser user = ldap.getLdapUser("(uid=chthonios)").getBody();
```

| Method | Body of the reply |
| --- | --- |
| `getLdapUsers(query)` | A list of `LdapUser` |
| `getLdapUser(query)` | One `LdapUser`, or `null` unless exactly one entry matches |
| `getLdapGroups(query)` | A list of `LdapGroup` |
| `getLdapGroup(query)` | One `LdapGroup`, or `null` unless exactly one entry matches |
| `getLdapResults(query)` | A list of maps from attribute name to values |

`query` is an LDAP filter. Escape any input that you put in it. An empty filter is refused.

Each method also takes a base, a scope and a page size, in that order. Leave out the ones you don't need, or pass
`null`, to use the defaults.

## Add and remove attribute values

```java
ldap.addLdapAttributes("cn=readers,ou=groups,dc=example,dc=org",
    Map.of("uniqueMember", List.of("uid=alice,ou=people,dc=example,dc=org")));
```

`removeLdapAttributes` takes the same arguments. **An attribute with an empty list of values is removed entirely.**

## Settings

| Property | Default |
| --- | --- |
| `chthonios.adapter.ldap.urls` | `ldap://localhost:389` in `deployment-all` |
| `chthonios.adapter.ldap.username`, `….password` | The account that the adapter signs in with |
| `chthonios.adapter.ldap.default.base` | `ou=people,dc=dev,dc=chthonios,dc=org` |
| `chthonios.adapter.ldap.default.scope` | `subtree` |
| `chthonios.adapter.ldap.default.page.size` | `1000` |
| `chthonios.adapter.ldap.queue.uri` | The queue that the adapter listens on |
| `chthonios.adapter.ldap.queue.uri.sdk` | The queue that the client sends to |

The adapter does not check who sends it a message. Limit who can write to its queue.

## The development directory

The `standalone` and `in-memory` profiles run a directory inside the application, on port 8389. Its entries come from
`data/ldif/1/chthonios.ldif` under `chthonios.home`, which is `~/.chthonios` by default. The first start copies the file
there, and later starts do not replace it.

Edit the file and restart to change the directory. Changes made while it runs are lost when it stops.
