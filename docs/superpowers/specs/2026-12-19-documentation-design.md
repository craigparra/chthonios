# Documentation rewrite: design

Status: approved 2026-12-19

## Intent

Chthonios is one person's project, in one person's style. Its documentation says what is here and how it
behaves. It does not argue for the choices, sell them, or address an imagined team.

The documentation inherited from the upstream ESB did the opposite. It explained its virtues, recorded one
person's choices as if a group had weighed them, and described an employer's estate.

## Goals

- A reader can find out what each module does, how a call travels, and how to run the pieces together or apart.
- Every statement matches the code in this repository.
- One page holds the design. There are no decision records.

## Non-goals

- A documentation site, generator or linter.
- Changes to code, configuration or Javadoc.
- Rewriting the changelog or the working papers in `docs/superpowers/`.

## What would make this a failure

- Benefits presented as facts: "scalable", "resilient", "the point is", "worth internalising".
- Apologies or defensiveness about the style, which are the same fault reversed.
- Upstream facts carried over unchecked: CockroachDB, Kong, Anthos, data centres, removed modules.

## Approaches

1. **One design page (chosen).** The choices were a single author's, so they are stated as how the project
   works. Rejected alternatives are not recorded here. The upstream records remain in the upstream repository.
2. **Port the relevant decision records, trimmed.** Keeps the history, but also keeps the claim that options
   were weighed by a group. Rejected for that reason.

## The pages

| Page | Action | Content |
| --- | --- | --- |
| `README.md` | Rewrite | What it is, run it, first call, module list, links. Builds on the edits already in the working tree. |
| `docs/design.md` | New | The design page, outlined below. |
| `docs/modules.md` | New | Every module in the Maven build: what it does, what it needs, its page if it has one. |
| `docs/iac/index.md`, `declarative-model.md`, `how-to.md`, `controllers-and-operators.md`, `rbac.md`, `resource-reference.md` | Edit | Remove the preaching, check facts against `api-iac`, replace employer names and examples. |
| `docs/iac/worked-example.md` | New, replaces `launch-v2.md` | A neutral example of custom kinds, rules, routes and events working together. |
| `docs/iac/knative.md`, `resource-scope.md`, `resource-scope-contract.md` | Light edit | Voice only, plus any factual errors found. |
| `docs/api-inbox.md`, `api-notify.md`, `bus-mail.md`, `directory-client-credentials.md`, `iam-environments.md`, `list-expansion.md`, `service-authentication.md` | Light edit | Voice only, plus any factual errors found. |
| `docs/api-message.md`, `api-user.md`, `bus-http.md`, `iam-interactive-login.md`, `iam-realms.md` | Wait | The `user-5-teams` branch changes all five. Edit after it merges. |
| `docs/decisions/` | Remove | Current behaviour from 0064 and 0065 goes into the design page or the IAM pages. The selector rule goes into `list-expansion.md`. |

`docs/architecture.md`, `docs/module-reference.md` and `docs/decisions/index.md` are linked from the README but
do not exist. The new pages replace those links.

## The design page

It describes, in this order:

1. **The Spring and Camel hybrid.** Spring Boot supplies the beans, configuration, HTTP controllers and
   security. Camel supplies the routes. A service's route class is both a Spring component and a Camel
   `RouteBuilder`, and usually the `Processor` for its own route. An operation header selects the method to call.
2. **The shape of a module.** The `api`, `bus`, `sdk`, `service`, `model` and `conf` packages, shown with `api-cache`.
3. **How a call travels.** The caller uses an SDK class. The SDK sends JSON and `x-chth-*` string headers to a
   Camel URI. The URI is configuration, so the calling code is the same whichever transport is behind it.
   Correlation IDs and errors travel in headers too.
4. **Composition.** Modules are libraries and can also be built as executables. A deployment is a Maven module
   that lists the ones it wants. Provider plugins (`spi-*`) are added the same way.
5. **One set of modules, several deployments.** The example below.
6. **Identity.** Realms issue tokens, and each service checks them.
7. **Other fixed choices.** A short list: Java, Maven, Flyway, leader election, encrypted cache values.

### The deployment example

One generalised application calls the cache and sends mail. Its code does not change. Each shape gets a small
diagram, the modules included and the settings that differ.

| Shape | What runs | How calls travel |
| --- | --- | --- |
| Everything in one JVM | One process, embedded stores | `direct:` for requests, `disruptor:` for topics |
| One JVM with outside infrastructure | One process, with PostgreSQL, Hazelcast, ZooKeeper, LDAP and Artemis | `jms:` |
| One service moved out | The bundle without mail, and `bus-mail` on its own | `jms:` between the two |
| A process per service | Each module's own executable | `jms:` |

The page also states the limits found in the configuration. The `standalone` profile assumes one instance.
It has no request timeout, and it passes exchanges by reference, so header changes are visible to the caller.

The `http` profile is unfinished and is left out.

## Voice

- Present tense, active, short sentences. "You" for instructions, the component's name for behaviour.
- State the behaviour. Give a reason only when the reader needs it to use the thing correctly.
- Keep warnings about data loss, security and duplicate sends. They are not preaching.
- Idiosyncrasy is stated once, in the README, without comment.
- No "deliberately", "by design", "source of truth", "the point", or "worth noting".

## Checking

- Module lists are compared with the `pom.xml` files.
- Settings, headers, paths and class names are searched for in the code.
- The README commands and the single-JVM example are run. The split examples are run where the local Compose
  services allow it. Anything not run is reported.
- Relative links and anchors are checked across `README.md` and `docs/`.
- A search confirms that no employer names, hosts or project paths remain in the pages edited.

## Calls made here, open to correction

- ADRs 0064 and 0065 go too, not only the upstream ones. Git keeps them.
- `launch-v2.md` is untracked here, so Git does not keep it. The original is upstream in
  `bus/projects/docs/iac/launch-v2.md`.
- Working papers under `docs/superpowers/` that link to removed pages are left alone as history.
- "Why This Project" leaves the README with no replacement.
