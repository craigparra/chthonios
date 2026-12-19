# Documentation Rewrite Implementation Plan

> Executed natively in one session with superpowers:executing-plans. No commits: the working tree holds other edits.

**Goal:** Make the documentation state what Chthonios does, without arguing for it.

**Spec:** [documentation design](../specs/2026-12-19-documentation-design.md)

## Global constraints

- Present tense, active, short sentences. No benefits, no apologies.
- Every module, setting, header, path and class named is found in the code first.
- Leave `api-message`, `api-user`, `bus-http`, `iam-interactive-login` and `iam-realms` until `user-5-teams` merges.
- Leave the `http` profile out of new text.

## Review focus

- A reader copies a command and it fails: run the README commands.
- A link or anchor goes nowhere: check all of them by script.
- An upstream fact survives unchecked: search for removed modules, hosts and products.
- A safety warning is lost with the preaching: compare warnings before and after.
- An untracked page is overwritten and cannot be recovered: copy `docs/` aside first.

## Tasks

- [x] 1. Link and leftover checker, run before any edit to record the starting failures
- [x] 2. `docs/design.md`, including the four deployment shapes
- [x] 3. `docs/modules.md`, compared with the Maven module lists
- [x] 4. `README.md`
- [x] 5. IaC pages: index, declarative-model, how-to, controllers-and-operators, rbac, resource-reference
- [x] 6. `docs/iac/worked-example.md`, then remove `launch-v2.md` and retarget its links
- [x] 7. Light edit of the remaining unblocked pages
- [x] 8. Move what still holds from `docs/decisions/`, then remove it and retarget its links
- [x] 9. Run the checker, the README commands and the deployment shapes
