# ResourceScope in Chthonios IAC

Server workstream brief · 16 December 2026 · [Agent-server working decisions](../../../../chthonios-context-agents-server/docs/superpowers/notes/2026-12-16-bounded-retrieval.md#keeping-a-decision-current)

## The race to prevent

The Secretariat checks the Orders plan against everything relevant to Ledger. A specialist then commits a counterexample before the Secretariat commits approval. The notification is dropped. Every resource examined by the Secretariat still has the same revision. The **collection** has changed, so a current approval must wait for reconciliation. An unrelated Billing change should leave it alone.

The server and agent-server workstreams proceed in parallel. The agent server will exercise this behaviour against a controlled service. This session owns the general IAC capability in Chthonios. Keep RDF semantics, agent mandates, attention obligations, relevance ranking and decisions about the adequacy of evidence in their respective domains. The linked notes assume adjacent checkouts.

## Agreed direction

- Define named, reusable resource scopes below the context pack. Keep definition identity and revision distinct from the server-maintained collection revision. Many consumers can use the same scope.
- Select by API group and version, kind, namespace, labels, annotations and indexed fields. Track membership through indexes. Evaluate old and new state, including moves, removals and changes that cause a member to leave.
- Every membership change advances the collection revision. For continuing members, default to sensitivity to every mutation. Allow explicit sensitivity to selected fields and annotations. Narrow sensitivity cannot hide a change in membership.
- Support bounded, acyclic composition by union, intersection and exclusion. Allow membership through an indexed, qualified reference to a member of another scope. Propagate affected changes transactionally. If a claim enters a scope, an existing refutation can become relevant without any write to the refutation itself.
- Couple the change in scope state to the member mutation, even when publication is disabled. Never depend on receiving a notification. Avoid scanning all resources, scopes or active commissions on each write.
- Enforce currency at the operation that commits a consequential decision. Preserve separate checks of current authority. An earlier successful client-side comparison cannot close the race.

## Shared behaviour to design against

These are proposed contract tests for both sessions. Settle the public interface during design.

1. Obtain an authorised, consistent basis for checking named scopes. Bind it to the issuing context, scope identities, definitions and collection revisions. Demonstrate how a paginated read detects change during reconciliation.
2. Commit a protected mutation conditionally against all required scopes. Order the checks and the mutation together. A concurrent relevant write either precedes approval and makes the old basis stale, or follows a valid approval. Avoid partial effects. Explain the limit for external side effects outside the database transaction.
3. Repeat with a new counterexample, a status relationship, removal of the last selecting label, a namespace move and an unrelated mutation. Test default and narrowed sensitivity, transitive membership, cycles, rollback and dry runs.
4. Replace a definition or delete and recreate a scope with the same name. An old basis cannot silently become current. Establish what consumers can rely on during initial indexing, index failure and rebuild.
5. Protect restricted scopes. A supervisor can privately challenge the Ledger prediction. A separate authorised reviewer supplies the assurance required by policy. Visible revisions, counts, errors and conditional responses must not reveal protected activity to an unauthorised participant. A routine review can be required even when no objection exists. Test what both participants can observe.

## Starting points in this checkout

- [ResourceRegistry](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceRegistry.java) resolves registered controllers and custom kinds. Compare a built-in type with a core CustomResourceDefinition. Either needs trusted transactional support for membership and revision maintenance.
- [ResourceIndexPolicy](../../iac/resource-reference.md#resourceindexpolicy) and [DatabaseResourceRepository](../../../api-iac/src/main/java/org/chthonios/iac/service/repository/DatabaseResourceRepository.java) show indexed writes and reindexing. A post-fetch selector over one page cannot establish complete membership. Inspect the cases where ordinary resource revisions do not change.
- Trace create, update, patch, delete, move, transform and custom verbs through [ResourceService](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceService.java), [ResourceServiceTransactions](../../../api-iac/src/main/java/org/chthonios/iac/service/ResourceServiceTransactions.java), controllers and repositories. Identify the actual transaction boundaries before choosing a hook.
- [Publication policies](../../iac/knative.md) govern disclosure and delivery. Scope maintenance must function independently.

## Start the server session

Use Superpowers brainstorming in the Chthonios server checkout. Start with the declaration model, ownership and authority to define a scope. Resolve the limits on indexing and dependency fan-out, behaviour of composed revisions, concurrent writes and safe conditional operations. Agree the common observable contract with the agent-server workstream before either side assumes a wire format. Preserve unrelated working changes. This brief authorises design exploration only. Bring the design back for approval before implementation.
