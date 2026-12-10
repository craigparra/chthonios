# Expanded lists require database-evaluated seed selectors

Accepted for same-kind list expansion.

An expanded list starts from every resource matching the seed query. The repository follows the requested relationship from those seeds, deduplicates the reached resources, then counts and pages that set.

Ordinary database-backed lists evaluate label and field selectors in `matchSelectors` after SQL pagination. Applying them there during expansion could include neighbors reached through an ineligible seed. Filtering a page of potential seeds before following the relation could omit neighbors reachable from later pages.

For a list request with `expand`, reject any parsed label or field selector with HTTP 400 Bad Request before executing the count or page query. Validate the parsed selector lists so the rule covers all HTTP aliases. The response should identify the incompatible selector and tell the caller that database-evaluated `where` filters are supported for seed selection.

| Request parameters | Expected behavior |
| --- | --- |
| `expand=children&w=key%20%3D%20platform` | Select seeds using the database filter, then expand. |
| `expand=children` with any of `labelSelector`, `selector`, or `l` supplying a label selector | Return HTTP 400. |
| `expand=children` with either `fieldSelector` or `f` supplying a field selector | Return HTTP 400. |

The decision applies whenever the caller requests expansion, including depth zero. Ordinary lists retain their existing selector behavior.
