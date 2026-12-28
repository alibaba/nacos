<!--
  Copyright 1999-2026 Alibaba Group Holding Ltd.

  Licensed under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License.
  You may obtain a copy of the License at

       http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.
-->

# ARD Protocol Spec

## 1. Scope

Nacos supports [ARD 1.0][ard] for local Agent, Skill, Prompt and MCP discovery.
Only the current online, visible and exportable `latest` version of each resource
participates. See the [migration guide](ard-v1-adaptation-spec.md) for the
upgrade from experimental versions and the scope of multi-version support.

The [AI Registry Adaptor](ai-registry-adaptor-spec.md) owns HTTP publication and
protocol mapping. Resource identity, lifecycle, permissions, indexing and retrieval
belong to the [AI Registry](ai-registry-spec.md) and
[AI Resource Search](ai-resource-search-spec.md). Resource writes use Nacos APIs and SDKs.

## 2. Discovery and responses

ARD runs on the adaptor port when `nacos.ai.ard.enabled=true`. It requires base
resource search to be enabled. All routes use Open API authentication, including
explicit credential validation on well-known routes; anonymous access follows the
deployment policy. Protocol errors use `{"errorCode":"...","message":"..."}`
without a Nacos `Result<T>` wrapper. Rejected credentials return 401 / `UNAUTHENTICATED`.

| Method and path | Response |
| --- | --- |
| `GET /.well-known/ai-catalog.json` and `GET /.well-known/ard.json` | Equivalent AI Catalog documents with `specVersion="0.9"` and one Registry entry. |
| `GET /v3/ai/ard/ai-catalog.json` | Namespace catalog with `specVersion="1.0"`, host metadata and all eligible entries across pages. |
| `POST /v3/ai/ard/search` | Latest online resources in `results`, with integer `score` in 0..100 and absolute Registry `source`. |
| `POST /v3/ai/ard/explore` | Facets over the complete visible, current matched set. |
| `GET /v3/ai/ard/agents` | Paginated `items` and `total` across all matching visible resources before the cursor is applied. |
| `GET /v3/ai/ard/artifacts` | The exact resource version and representation referenced by an entry. |

Proxy both well-known paths at the public domain root to the adaptor.
Both prefer `application/ai-catalog+json`, support `application/json` and send `Vary: Accept`.
`nacos.ai.ard.catalog.base-url` is the public adaptor origin and optional proxy prefix;
it does not inherit the main server's context path. The Registry entry URL is a base
URL to which consumers append `/search` once.

An entry requires an absolute `identifier`, a media `type` and exactly one of
`url` or `data`. Nacos publishes URLs and retains available display names.
The Registry entry includes the offline base `@context`. Search adds `score` and
`source`. Logical resource identifiers remain stable across versions and representations.

Manifest entries preserve supplied `representativeQueries` and their order.
Counts outside the recommended 2–5 produce a warning without affecting visibility
or search eligibility. The Registry supplies two discovery examples. Legacy catalogs,
Search and List return at most the first five and omit the field when fewer than two
exist; canonical indexes and artifacts retain all examples.

## 3. Queries and context

Search requires nonblank query text; Explore permits an absent query or empty text.
Standard `query.filter` values are strings or string arrays. Values within one
original key use OR, and different keys use AND, including aliases of the same field.
Legacy `query.filters` translates supported literal paths, preserving value conversion
and `values` precedence. Untranslatable conditions return 400. Only conditions
with the same original key and resolved field merge by OR.

JSON-LD 1.1 resolution applies the bundled base context before the request `@context`
(URI, object or array). Resolve plain terms, including dotted names, as a whole.
For paths starting with `$`, expand the first named child and match subsequent
member names literally. Use `$.metadata.resourceType` for the nested field.
`tags` and `$.tags[*]` match elements. `$.tags` selects the array itself.
Numbers and booleans cannot match strings. Only child names and wildcards
are supported. Array resets restore the base and null definitions remove terms.
Invalid contexts and paths return 400 / `INVALID_ARGUMENT`.

The following settings are Nacos deployment policy:

| Property under `nacos.ai.ard.context.` | Default and behavior |
| --- | --- |
| `allowed-uris` | Empty exact HTTP(S) URI allowlist; every external reference needs permission. The official base always resolves offline. No wildcards, user-info, fragments, redirects, HTTP Link traversal or forwarding of Nacos credentials. |
| `max-bytes` | 1048576 UTF-8 bytes per resolution across inline context and distinct remote documents, excluding the bundled base and cached repeats; must be positive. |
| `timeout-ms` | 3000 ms total remote-fetch budget per resolution; must be positive. |

External documents are cached only within one resolution. Denied, unavailable,
malformed or over-budget contexts return 400 without falling back to a context-free query.

Filter and facet evaluation uses the public projection. Missing fields yield no
matches or buckets. Internal representation and version catalogs stay private.
The `publisher` key derives only from an Appendix C URN. Local resources have no
bound publisher. `$.publisher.identifier` reads a member. Version equality is
exact, including build suffixes. A version filter cannot expose older releases.

Explore uses the same field resolution and aggregates the full matched set, not a
Search page. Facet keys retain the requested trimmed spelling; aliases keep independent
options and repeated identical keys use the last request. Facet limit defaults to 20,
caps at 100, and minimum count is 1. `GET /agents` uses its own quote-aware filter and
`orderBy` grammar, including single-quoted equality joined by `AND` and ISO date/instant
comparisons; it has no POST-style context parameter.

<a id="token-contract"></a>

## 4. Pagination

Search defaults to 10 entries and List to 20; both cap `pageSize` at 100.
Missing or nonpositive sizes use the default; larger sizes are clamped.
Follow `pageToken` to completion: short and empty pages may still have a continuation token.
Page size may change during traversal. Each page uses current data and permissions,
without snapshot guarantees.
A nonempty GET List `pageSize` must bind to a 32-bit integer. Fractional values, booleans,
nonnumeric text and integer overflow return 400 / `INVALID_ARGUMENT`; explicit invalid
credentials retain precedence and return 401 / `UNAUTHENTICATED`.

Tokens bind ARD 1.0, operation, namespace, query conditions and the exact version
of the last consumed resource. Enhanced tokens also bind provider configuration.
Sort ties use the full identifier and version. After authentication and request
validation, incompatible tokens, old revisions, changed or inaccessible anchors
and mixed pagination modes return 400 / `INVALID_ARGUMENT`.

On a pagination-state failure, discard the token and accumulated results, then restart
the original query with the same filters, context, namespace and options and a valid
identity. Continue with newly returned tokens. Other 400 responses are not automatic
retry signals; any automatic recovery is limited to one restart. Tokens have no
cross-version validity guarantee.

## 5. Registry identity and trust

`nacos.ai.ard.registry.publisher` identifies only the Registry entry's publisher.
An explicit value must be an ASCII FQDN (punycode supported), normalized to lowercase
without a final root dot. `nacos.ai.ard.catalog.trust.identity` requires this explicit
publisher. A configured absolute identity becomes the sole `contributor` in
`trustManifests[]`. Omit the array when unconfigured.

Recognized identities receive offline authority consistency checks: HTTPS host and
`did:web` DNS authority must match the publisher, while SPIFFE requires a lowercase
trust domain. HTTPS rejects user-info and invalid host/port; SPIFFE also rejects port,
query and fragment. `did:web` accepts a DNS name, optional `%3A` port and path segments,
not an IP address. HTTPS/did:web comparison ignores case, one final root dot and valid
ports; SPIFFE preserves trust-domain dots. Unknown schemes remain unverified declarations.
These checks do not establish domain ownership, delegation or signature validity.

Invalid publisher or conflicting identity produces 500 / `INTERNAL_ERROR` for
documents containing the Registry. Authentication takes precedence. Resource queries
and artifact downloads remain available. Only the namespace catalog retains the
singular trust projection and its supported identity-type hints.

Without a publisher the Registry uses `urn:nacos:ard:<E(host-id)>:registry`.
E is the prefix `n1_` plus unpadded Base64URL of the UTF-8 value.
Resources retain their original IDs and never inherit Registry trust.
Changing `nacos.ai.ard.catalog.host.identifier` changes the resource ID prefix.

## 6. Artifacts

Artifact URLs point to the adaptor's `/v3/ai/ard/artifacts` and carry the exact version,
content digest and representation key. Offline versions, digest mismatches and unavailable
representations return 404 / `NOT_FOUND`. Main server and adaptor may use separate ports.
Skill artifacts are complete `application/agent-skills+zip` archives; Prompt and MCP use
their native representations.
For MCP, `resourceName` is the canonical name within the namespace, not the compatibility
UUID. A nonblank optional `mcpName` must match it exactly; conflicts return 400 /
`INVALID_ARGUMENT`. Downloads still check the current caller's read access.

Agent supports `application/a2a-agent-card+json` when the common latest version contains
a valid complete A2A card, and `application/vnd.nacos.ai-agent+json` for the versioned
Nacos definition. The latter follows the [Agent artifact schema][agent-artifact] and
excludes Runtime endpoints, health observations, Publishers, heartbeats and management
fields. Declared address defaults do not imply live health checks.

One logical Agent produces at most one entry per request. Without a type filter,
pure A2A latest prefers its A2A card and multi/custom-protocol latest prefers the Nacos
definition. Type filters select an available representation in deterministic primary
order using `resourceType=agent` and `artifactKinds`, before totals and pagination.
Representation selection changes the artifact URL, not the logical identifier.

## 7. Support limits

Discovery uses the current shared index and may be incomplete before convergence.
MCP artifact lifecycle enforcement remains incomplete. External manifest/webpage ingestion,
full upstream federation, arbitrary vocabulary storage and
resource publisher/trust management are unsupported; this is not full Registry conformance.
Federation values `auto` (default), `referrals` and `none` currently execute locally,
with empty referrals.

Optional Jev filtering uses the same threshold for Search and text-based Explore.
Explore evaluates all candidate windows under one deadline and discards all scores
if any window fails. The Search header `X-Nacos-ARD-Enhancement` reports `disabled`,
`applied`, `partial` or `bypassed`. Scores remain unchanged. The default is disabled.
See [AI Resource Search](ai-resource-search-spec.md) for the shared runtime contract.

## 8. Compatibility

Upgrade discovery and queries together. Refresh caches and restart pagination
after an upgrade or rollback. Only the namespace catalog keeps the original format.
See the [ARD 1.0 test design](../../../test/openapi-test/ARD_V1_TEST_DESIGN.md).

[ard]: https://github.com/ards-project/ard-spec/blob/26273d71ca20f8147d769b11477f3b135199ea25/spec/ard.md
[agent-artifact]: ../../schemas/ai/agent/agent-artifact.schema.json#/$defs/NacosAgentArtifact
