# Roles

How to secure a new IAC server and grant access to it.

- [Secure a new server](#secure-a-new-server)
- [Grant access](#grant-access)
- [How a request is authorised](#how-a-request-is-authorised)
- [Subjects](#subjects)
- [Namespace parents](#namespace-parents)
- [Problems](#problems)

## Secure a new server

A new server has no roles, and **a request that no role mentions is allowed**. Anyone who can reach the service can
change it, including its roles.

Set `CHTHONIOS_PASSPHRASE` before the first start, or copy the generated passphrase from the log. Then apply a role that
covers everything, bound to the `chthonios` passphrase.

```bash
curl -sS -X POST "$IAC/resources" -H 'Content-Type: application/yaml' \
  -H "x-chth-iam-passphrase: $CHTHONIOS_PASSPHRASE" --data-binary @- <<'YAML'
apiVersion: rbac.chthonios.org/v1
kind: Role
metadata:
  name: super
spec:
  rules:
    - apiGroups: ["*"]
      resources: ["*"]
      verbs: ["*"]
---
apiVersion: rbac.chthonios.org/v1
kind: RoleBinding
metadata:
  name: super
spec:
  roleRef:
    kind: Role
    name: super
    apiGroup: rbac.chthonios.org
  subjects:
    - kind: Cryptograph
      name: chthonios
      apiGroup: iac.chthonios.org
YAML
```

The wildcard rule now matches every request, so every request needs a binding that allows its caller.

Check that an anonymous request sees nothing.

```bash
curl -sS "$IAC/kinds/Role"
```

The reply has an empty `items` list.

> **Bind an administrator first.** If the first binding you create leaves you out, you lose access to whatever its role
> covers. If that includes `RoleBinding`, you cannot undo it through the API.

## Grant access

A `Role` lists what may be done. A `RoleBinding` says who may do it. Both go in the namespace they apply to.

```yaml
apiVersion: rbac.chthonios.org/v1
kind: Role
metadata:
  namespace: my-team
  name: deployment-approver
spec:
  rules:
    - apiGroups: [myteam.example.org]
      resources: [DeploymentRequest]
      verbs: [get, list, approve, reject]
---
apiVersion: rbac.chthonios.org/v1
kind: RoleBinding
metadata:
  namespace: my-team
  name: deployment-approver
spec:
  roleRef:
    kind: Role
    name: deployment-approver
    apiGroup: rbac.chthonios.org
  subjects:
    - kind: Group
      name: my-team-leads
      apiGroup: rbac.chthonios.org
```

- The binding and its role must be in the **same namespace**. A binding in `my-team` cannot use a role in `default`.
- Roles add up. There is no rule that denies. If any binding allows the request, it is allowed.
- A binding cannot be updated. Delete it and create it again.
- A role cannot name a kind or verb that does not exist.
- `resourceNames` in a rule limits it to the named resources.

## How a request is authorised

1. If the caller has a token, its scopes are checked. Reading needs `iac:read` or `iac:write`. Everything else needs
   `iac:write`.
2. The service finds the bindings that cover the request's namespace. A binding covers its own namespace and the
   namespaces below it. A binding in `default` covers all of them.
3. It keeps the bindings whose role has a rule for this API group, kind, name and verb.
4. If there are none, the request is **allowed**.
5. Otherwise the caller must be a subject of one of them.

| Reply | Meaning |
| --- | --- |
| `401` | A rule matched and the request had no credentials |
| `403` | A rule matched and none of its subjects is the caller, or the token lacks the scope |
| `503` | The caller's groups were needed and IAM could not supply them |

List requests do not fail for resources you may not read. They leave those resources out.

The fourth step works one verb at a time. A role that covers only `delete` on a kind leaves `create` open to everyone.
The `super` role above prevents that.

[Service authentication](../iam/iac-access.md) covers tokens, scopes and group lookups.

## Subjects

| `kind` | `apiGroup` | `name` |
| --- | --- | --- |
| `User` | `rbac.chthonios.org` | A user name. Machine clients are named `client:<id>`. |
| `Group` | `rbac.chthonios.org` | A group that IAM reports for the caller |
| `Cryptograph` | `iac.chthonios.org` | A [`Cryptograph`](resource-reference.md#cryptograph) in the binding's namespace |

Two group names are special. `system:authenticated` is anyone with a valid token. `system:unauthenticated` is anyone
without one.

In a deployment with several realms, names outside the default realm are qualified. See
[Service authentication](../iam/iac-access.md).

A `Cryptograph` caller sends its passphrase in the `x-chth-iam-passphrase` header. Use one for scripts that run before
IAM is available.

## Namespace parents

A binding in a parent namespace also covers its children. The parent is set by an annotation on the child, as
[Namespaces](declarative-model.md#namespaces) describes. The name has no effect.

Put a binding as low in the tree as it will go. A wider binding cannot be narrowed further down.

## Problems

**`400 … not supported`.** The kind does not have that verb. Roles are not involved.

**A role seems to have no effect.** Another binding already allows the request. Look in `default` and in the parent
namespaces.

**`attempting to reference role … that does not exist`.** The role is missing, or is in a different namespace from the
binding.

**A child namespace does not inherit a binding.** Check its `iac.chthonios.org/parent-resource` annotation.

**One instance uses old roles.** It is not receiving events. Check its connection to the broker.
