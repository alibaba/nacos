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

# ARD 1.0 adaptation proposal

**Under review. No implementation yet.** [#16226][issue] targets [ARD 1.0][release]
in Nacos 3.3.2. The [ARD v0.91 specification](ard-protocol-spec.md)
describes current behavior. Review this proposal and the [test design][tests]
together and obtain maintainer agreement in the issue before implementation.
[简体中文](../../zh-cn/ai/ard-v1-adaptation-spec.md)

Scope for 3.3.2 covers the protocol in `ai-registry-adaptor` for local Agent,
Skill, Prompt and MCP discovery. Publish only each resource's current Nacos
`latest` version. Defer the [#16226][issue] acceptance case for discovering
multiple online versions of a resource at once.
Keep the activation switches, adaptor port, Open API authentication and resource
write APIs. External ingestion, cross-registry federation, signature verification
and the consumption changes in [#16034](https://github.com/alibaba/nacos/issues/16034)
remain separate.

## 1. Direct upgrade and client migration

This proposal treats ARD 0.x as experimental. After the upgrade, both well-known
URLs publish the 1.0 catalog. Search, Explore and List use only the 1.0 rules.
There is no version header, switch or separate legacy query implementation.
`Accept` selects the discovery media type. Include `Accept` in `Vary` on discovery
responses. `@context` only resolves terms.

| Existing use | Upgrade action |
| --- | --- |
| Search by text, `type` or `tags` | Keep the same paths and common fields. Filters apply only to the version published for discovery as described in section 4. |
| Read a well-known document | Read `entries` at either path. Avoid relying on `host` or inferring ARD version from `specVersion`. Migrate from `trustManifest` to `trustManifests[]`. |
| Cache or deduplicate by identifier | Logical IDs remain stable. Cache artifacts by `(identifier, version)`. When `latest` changes, use the new entry's URL and digest. |
| Use dotted paths or `query.filters` | Migrate to `query.filter` and JSONPath per section 5. Converted inputs use the same 1.0 query rules. |
| `GET /v3/ai/ard/ai-catalog.json` | Retain the existing namespace catalog format and latest resource listing. This independent endpoint does not expose legacy Search, Explore or List. |
| `GET /v3/ai/ard/artifacts` | Retain URL parameters and recheck access for the exact version, representation and applicable digest. |

Document these changes in the release notes. During rolling upgrades, verify
queries and downloads from both discovery URLs on upgraded nodes before switching
discovery and queries together. After upgrade or rollback, refresh discovery caches, discard
tokens and accumulated pages, and restart queries. Avoid paging across releases.

## 2. Discovery and entries

Under [ARD §§4, 5.1 and Appendix D][ard] and the [pinned schemas][schemas],
`GET /.well-known/ai-catalog.json`
and `GET /.well-known/ard.json` publish equivalent catalogs given the same
configuration and public origin. Prefer `application/ai-catalog+json` and serve
the same JSON to callers accepting only `application/json`. All nested values
must be valid RFC 8785 input. Canonical byte order on the wire is optional.

| Field | 1.0 contract |
| --- | --- |
| `specVersion` | Use `"0.9"` from the pinned [AI Catalog v0.9][catalog] at both well-known URLs. Only the existing namespace catalog retains `"1.0"`. Neither value selects an ARD version. |
| `entries` | Publish only this Registry with type `application/ai-registry+json`, the base `@context` and two representative queries. Do not enumerate namespaces. If present, `host` includes `displayName`. |
| Registry `url` | Use the absolute public base including any proxy prefix and `/v3/ai/ard`, e.g. `https://example.org/proxy/v3/ai/ard`. Append `/search`, `/explore` or `/agents` once. |
| Entry, Search `results[]`, List `items[]` | Each carries an absolute URI `identifier`, a media `type` and exactly one of `url` or `data`. Nacos emits `url`. Resource URLs point to artifacts. Include `version` whenever resolved. |
| Recommendations | Retain `displayName` where available. Publishing 2–5 `representativeQueries` is recommended. Missing or unusual counts warrant warnings only. Search and List may omit examples. |
| Search results | Include integer `score` from 0 to 100, absolute Registry `source` and `updatedAt` whenever available. A relevance score carries no trust assertion. |

## 3. Identity and trust

[Appendix C][ard] defines `urn:air:<publisher>:<name>[:<kind>]` with an FQDN
publisher. Preserve publisher-authorized IDs exactly. Compare entire strings
case-sensitively, including kind and escaping. A version, representation, request
Host or download URL never changes logical identity.

- With `nacos.ai.ard.registry.publisher`, retain `urn:air:<publisher>:registry:nacos`.
  Without an explicit publisher, use `urn:nacos:ard:<E(host-id)>:registry` with
  `host-id` from `nacos.ai.ard.catalog.host.identifier`. This changes the Registry
  ID on upgrade. Refresh discovery caches and do not treat a deployment
  prefix as a publisher.
- When a resource has its own authoritative publisher domain, use
  `urn:air:<publisher>:<E(namespace)>/<E(name)>:<E(type)>`. Reuse `E`, the `n1_`
  prefix followed by unpadded Base64URL of UTF-8 bytes, for publication and lookup.
  Existing local resources lack this authority. Preserve their absolute URIs.
  Old multi-segment IDs may raise conformance warnings and supply no derived
  publisher. Never infer a resource publisher from Registry, owner, provider or host.
- Map a valid configured Registry identity to an absolute `contributor` URI
  in one element of `trustManifests`. Keep the explicit publisher and recognized
  authority checks. Omit the array when unconfigured. Do not copy legacy fields
  such as `identityType` into it or propagate Registry identity to resources.
  Attribute each claim independently without implying verification. A subject
  must agree with the entry on version presence and value. Invalid Registry
  configuration returns 500 / `INTERNAL_ERROR` only on documents containing the
  Registry. Resource queries and downloads remain available.

## 4. Published versions and version filters

Under [ARD §§4.6 and 5.3][ard], `version` must match the artifact's declared
version. `1.0` and `1.0.0` are distinct strings. Require unique `(identifier, version)`
pairs per document. An unversioned entry must be alone for its ID. Never fetch
artifacts at query time to resolve a version.

**Nacos publication policy.** In 3.3.2 the [shared index](ai-resource-search-spec.md)
supplies at most one entry per identifier in the requested namespace, the exact
version referenced by `latest`. The resource must be enabled and visible to the
caller. The version must be online, exportable and current. Otherwise exclude the
resource. Other online versions remain outside discovery. The adaptor never
reselects a version by SemVer or timestamp or emits the label `latest` as a version.

1. Search and Explore apply structured filters to published entries. Match the
   exact version string for `version`, its term aliases and `$.version`. Match any
   of the supplied values within the published set. For each Agent choose the first
   available representation satisfying the filter in the existing primary order.
   Count the Agent only once even if both A2A and Nacos representations match.
2. Apply text relevance to the matches. Search requires nonblank
   `query.text`. Explore permits an absent query. Use the same cutoff and
   enhancement policy for identical queries. Explore computes `resultType.facets`
   over the full matched set, counting each item once per bucket.
3. List (`GET /agents`) keeps its separate quoted
   filter, `AND`, time comparisons and `orderBy` grammar and supports exact
   `version` equality. Count all visible matching `(identifier, version)` pairs
   before pagination in `total`. Each ID contributes at most once. An empty
   result has `items: []` and `total: 0`.

For example, Agent `1.0.0` supports A2A and `2.0.0` supports only the Nacos
definition. Both are online and `latest` points to `2.0.0`. An A2A filter or a
filter for `1.0.0` alone returns no match. Selecting both versions returns only
`2.0.0`. Explore counts one item and unfiltered List also counts one. Discovery
returns `1.0.0` only after the resource lifecycle moves `latest` to it and the
index converges. Existing rules for exact artifact URLs remain unchanged.

**Module boundaries.** The adaptor maps protocol fields, paths and responses.
Reuse search, aggregation and visibility checks in `ai`. Use the same filters
for the List page and count, omitting the cursor for the count. Never filter a
page after retrieval, expand a version catalog, download artifacts per hit or
scan the resource store. Keep the shared index, backfill, storage schema and
resource lifecycle unchanged.

## 5. Filters and facets

Use the [ARD Filter Path Profile in §5.3.1][ard] for `query.filter` in
`POST /search` and `POST /explore` and for facet `field`. Retain the offline base
context, request allowlist, timeout and size limits. Accept strings or string
arrays. Values within a key use OR. Different original keys use AND, even for aliases.

| Key | Meaning |
| --- | --- |
| `tags`, `org.example.topic` | Expand ordinary terms through JSON-LD, preserving dots in names. An array term matches any element. |
| `publisher` | Derive only from an Appendix C URN. Unbound entries yield no match or bucket. `$.publisher.identifier` reads a JSON member. |
| `$.tags[*]`, `$['ex:term'][*]` | Resolve the first name in context and traverse subsequent JSON literally and case-sensitively. Allow one name or wildcard per child segment. Any selected node can equal any constraint. `$.tags` selects the array itself and cannot match a string. |

Evaluate only indexed, publishable fields. Missing members yield no matches
or empty buckets. Never expose internal index fields. Two paths through one
array may match different elements. Return 400 for bare `$`, malformed paths,
a first segment without a named term, descendants, indices, slices, multiple
selectors or expressions. List retains its separate GET grammar.

### Converting legacy input

Use 1.0 rules for standard `query.filter` and facet `field`. Clients that use
`metadata.resourceType` for a nested member should send `$.metadata.resourceType`.
Never retry an unmatched dotted term as a path. That could override JSON-LD bindings.

Accept the existing Nacos `query.filters` array only as migration input at the
adaptor boundary. For supported `fieldPath` values retain literal field names,
`values` precedence over `value` and existing value conversion. For example, map
`metadata.resourceType` to `$.metadata.resourceType` and `tags` to the tags term.
Group constraints with OR only when both original key and resolved target agree.
Use AND across groups. Return 400 for legacy conditions that cannot be translated
unambiguously. Never drop a condition and broaden the result set. Converted and
standard inputs share filtering, sorting, aggregation and pagination.
New clients should use the standard syntax.

Keep namespace binding. The `namespaceId` query parameter defaults to `public`.
A request body alone cannot switch namespaces. Conflicts return 400. Search
accepts `auto` (default), `referrals` and `none` for `federation`. All run
locally without external referrals. Reject other values with 400. Explore
requires at least one facet with a nonblank `field`. Its `limit` defaults to 20
and caps at 100. The minimum `minCount` is 1.

## 6. Pagination, errors and review

Search and List default to 10 and 20 items respectively. Use the default for
nonpositive sizes and cap larger requests at 100.
Break sorting ties by full ID and version. Bind opaque tokens to the protocol,
operation, namespace, query conditions and version anchor. Page size may change.
Recheck authorization and eligibility on each page. Reject invalid or cross-version
tokens with 400 on validation. Never silently restart. Follow the existing
[recovery rules](ard-protocol-spec.md#token-contract) without assuming a snapshot.

Keep the `errorCode` and `message` envelope. Rejected explicit credentials take
priority with 401 / `UNAUTHENTICATED`. Parameter, context and path errors return
400 / `INVALID_ARGUMENT`. Unavailable exact Agent artifacts return 404 / `NOT_FOUND`.
No additional guarantees are made for historical MCP downloads.

Before implementation, confirm publication of `latest` only, client migration
and unbound ID mapping in [#16226][issue]. Review how nested paths map to current
predicates and how optional Jev filtering, currently limited to Search, can meet
the aggregation requirement in section 4. Document and review any limitations
before extending shared search. Record offline contracts, unit tests and live
HTTP evidence separately per the [test design][tests].

[issue]: https://github.com/alibaba/nacos/issues/16226
[release]: https://agenticresourcediscovery.org/updates/2026/12/17/ard-10-released/
[ard]: https://github.com/ards-project/ard-spec/blob/26273d71ca20f8147d769b11477f3b135199ea25/spec/ard.md
[catalog]: https://github.com/Agent-Card/ai-catalog/blob/579333fa30f843e7573deab9e2b2aa6b1b28f2a2/specification/ai-catalog.md
[schemas]: https://github.com/ards-project/ard-spec/tree/26273d71ca20f8147d769b11477f3b135199ea25/spec/schemas
[tests]: ../../../test/openapi-test/ARD_V1_TEST_DESIGN.md
