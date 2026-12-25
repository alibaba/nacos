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

# Remote Agent Discovery Protocol Spec

| Item | Value |
|---|---|
| Status | Experimental; normative for protocol version `0.5.0` |
| Protocol version | `0.5.0` |
| Scope | Remote Agent search, discovery, watch, and runtime endpoint publication |
| Goal | Return Agent calling descriptors and currently available addresses through a small, stable model |

This document defines the transport-independent core semantics of the Nacos
Remote Agent Discovery (RAD) protocol. HTTP, gRPC, and SDK bindings may use
native types, but their wire fields and observable behavior MUST be equivalent
to this specification.

## 1. Positioning And Scope

RAD answers two questions:

1. Which Agents may satisfy a requirement when the target is not known?
2. Which calling protocols and endpoints are available for a selected Agent
   version?

RAD returns metadata needed to call a remote Agent. It does not proxy the call
and does not define Agent message, task, or session protocols.

### 1.1 Operations

RAD 0.5.0 defines five operations:

| Operation | Input | Output | Semantics |
|---|---|---|---|
| `Search` | `AgentSearchRequest` | `AgentCatalogPage` | Search candidate Agents with pagination |
| `Discover` | `AgentDiscoveryRequest` | `AgentDiscoveryResult` | Return one complete calling snapshot for an Agent version |
| `Watch` | `AgentDiscoveryRequest` | Logical `AgentDiscoveryResult` stream | Observe complete replacement snapshots through a Binding-defined invalidation and re-fetch flow |
| `Register` | `AgentEndpointRegistrationBatch` | Success or error | Replace the current publisher's complete runtime endpoint batch |
| `Deregister` | `AgentEndpointDeregistrationBatch` | Success or error | Remove endpoint keys from the publisher's desired batch |

`Watch` reuses the `Discover` request and result as its public input and
logical output. A transport Binding may deliver only a change hint and require
the Consumer to execute an authorized Discover before publishing the next
complete snapshot to the application. Such transport envelopes are not RAD
root messages.

### 1.2 Out Of Scope

RAD 0.5.0 does not define Agent management lifecycle, client connection and
reconnection, internal storage, historical compatibility, MCP, call proxying,
credentials, retries, or load balancing. Agent resource and version semantics
are defined by the [Agent Management Spec](./agent-management-spec.md).

## 2. Common Constraints

### 2.1 Namespace

Every operation executes in exactly one effective namespace.

- A top-level request carries `namespaceId` once.
- Nested Agent references, filters, and endpoints do not repeat it.
- A binding may obtain the value from client configuration or request context.
  It MUST normalize the default namespace to `public` before entering RAD core
  semantics.
- Cache, watch, authorization, and publisher-contribution keys MUST include the
  effective namespace.

`namespaceId` follows the Nacos namespace contract and contains 1 to 128
characters from `[A-Za-z0-9_-]`.

### 2.2 Agent, Protocol, And Label Identity

The public Agent identity is `(namespaceId, agentName)`.

`agentName` MUST:

- contain 1 to 64 printable ASCII characters;
- contain at least one non-space character;
- be compared case-sensitively and verbatim;
- not be trimmed, lowercased, slugged, or otherwise rewritten.

`protocol` contains 1 to 32 characters and matches
`[A-Za-z0-9][A-Za-z0-9-]{0,31}`. `label` contains 1 to 64 characters and
matches `[A-Za-z0-9][A-Za-z0-9._-]{0,63}`. Both are case-sensitive.

`latest` is a reserved label that resolves to the Agent's current latest
version. It MUST NOT appear in `AgentVersionSummary.labels`.

### 2.3 Agent Version

An Agent version uses `MAJOR.MINOR.PATCH[-PRERELEASE]` and has a maximum length
of 64 characters. Numeric core identifiers MUST NOT contain leading zeroes.
Prerelease identifiers are dot-separated `[0-9A-Za-z-]+` values. A prerelease
identifier containing only digits MUST NOT contain leading zeroes unless it is
exactly `0`.

RAD 0.5.0 does not accept build metadata. Version identity and comparison are
case-sensitive. Ordering follows SemVer precedence and MUST NOT first convert
the version to a fixed-width integer.

### 2.4 Version Range

`versionRange` uses Maven/POM-style interval brackets, but every boundary is an
Agent version from Section 2.3 and comparison uses RAD SemVer rather than
Maven `ComparableVersion`.

| Form | Match rule |
|---|---|
| `[1.0.6]` | Match only `1.0.6` |
| `[1.0.0,1.0.6]` | `1.0.0 <= version <= 1.0.6` |
| `[1.0.0,2.0.0)` | `1.0.0 <= version < 2.0.0` |
| `[1.0.0,)` | `version >= 1.0.0` |
| `(,2.0.0)` | `version < 2.0.0` |

RAD 0.5.0 accepts one exact version or one continuous interval. It does not
accept a union of versions or intervals. An expression contains no spaces and
has at least one boundary. A missing lower boundary uses `(` and a missing
upper boundary uses `)`.

When both boundaries exist, the lower boundary MUST precede the upper boundary.
Equal boundaries are valid only when both ends are inclusive; the server then
canonicalizes `[version,version]` to `[version]`. Every other equal-boundary
form is invalid. An interval such as `[1.0.0,2.0.0)` promises only the stated
SemVer comparisons; prerelease versions are evaluated by SemVer precedence.
The server stores and compares the canonical form.

### 2.5 Protocol Version Negotiation

A binding declares support for RAD 0.5.0 through its documentation or Nacos
capability negotiation. RAD root messages do not carry a protocol-version or
schema-version field.

## 3. Public Model

### 3.1 Root Messages

The schema exposes exactly six root messages:

| Root message | Purpose |
|---|---|
| `AgentSearchRequest` | `Search` request |
| `AgentCatalogPage` | `Search` result |
| `AgentDiscoveryRequest` | `Discover` and `Watch` request |
| `AgentDiscoveryResult` | `Discover` and `Watch` complete snapshot |
| `AgentEndpointRegistrationBatch` | Complete desired batch for `Register` |
| `AgentEndpointDeregistrationBatch` | Publisher-client desired-state command for `Deregister` |

A language binding may reuse an exactly equivalent native type. For example,
Java may implement `AgentCatalogPage` as `Page<AgentSummary>` rather than
introducing another page class.

### 3.2 Common JSON Rules

- An absent optional reference value MAY be omitted or represented as `null`; both mean absent. Required values and Endpoint priority, weight, healthy, and enabled MUST NOT be null.
- Ordinary objects reject unknown properties.
- Only `nativeDescriptor` and explicitly declared `metadata` maps are open
  content.
- An optional request array contains at least one item when present. A required
  empty response collection is explicitly returned as `[]`; an optional
  response collection whose schema declares `minItems: 1` is omitted when
  empty.
- An empty filter object `{}` means no filtering.
- An empty metadata object `{}` is canonicalized to field omission. An empty
  `metadataSelector` is equivalent to no metadata filtering.

### 3.3 `AgentSearchRequest`

| Field | Required | Semantics |
|---|:---:|---|
| `namespaceId` | Yes | Effective namespace |
| `agentNameContains` | No | Case-sensitive literal substring match on `agentName` |
| `tagsAll[]` | No | Agent contains every supplied tag |
| `protocolsAny[]` | No | At least one online Version exposes any supplied calling protocol |
| `pageNo` | No | One-based page number; default `1` |
| `pageSize` | No | Page size; default `20`, maximum `100` |

Protocol filtering is a RAD result-semantic requirement, not a physical-index
contract. An implementation may evaluate the online Version catalog or use an
independent derived index. It must not encode protocol values as public Agent
tags.

Characters such as `%` and `_` that are special to a backing query language
MUST be treated as literals.

### 3.4 `AgentCatalogPage`, `AgentSummary`, And `AgentVersionSummary`

AgentCatalogPage retains totalCount, pageNumber, pagesAvailable and pageItems[]. Each entry
uses the discovery-catalog projection of AgentSummary:

```text
agentName / displayName? / description? / iconUrl? / provider? / tags?
versionInfo {
  labels { latest: version, customLabel?: version }
  onlineVersions[] AgentVersionSummary { version, labels[]?, protocols[] }
}
```

- onlineVersions lists every online version in descending SemVer order without duplicates;
  protocols is nonempty and unique.
- The label map contains only online targets and requires latest. Per-version labels exclude
  latest and may be omitted when absent. Both label representations are consistent projections
  of the same facts.
- Omit namespaceId, management fields, extensions, editingVersion, reviewingVersion, descriptors
  and endpoints. Shared Java AgentSummary/AgentVersionInfo/AgentVersionSummary types are populated
  according to the query's field boundary.
- Read latest from versionInfo.labels["latest"] and the count from onlineVersions.length;
  top-level latestVersion/versions and a separate onlineCnt are no longer returned.
- The complete online list has no product-level hard limit and must not be silently truncated;
  binding response-size limits and errors remain applicable.
- Search does not promise a healthy endpoint. Discovery selection and endpoint behavior retain
  the rules in the following sections.

### 3.5 `AgentReference`

| Field | Required | Semantics |
|---|:---:|---|
| `agentName` | Yes | Agent name in the effective namespace |
| `version` | No | Select one online exact version |
| `label` | No | Resolve a label to one online version at request time |

`version` and `label` are mutually exclusive. Definition metadata always
resolves to one exact online version. When both are absent, that definition is
the current latest version, while Runtime Endpoint discovery uses every online
version as its compatibility target set. Explicit `label=latest` is different:
both definition metadata and Runtime Endpoints are restricted to the current
latest version. An exact version or any other label also uses one resolved
version for both parts.

### 3.6 `AgentDiscoveryFilter`

Every filter field is optional:

| Field | Semantics |
|---|---|
| `protocols[]` | Allowed calling protocols |
| `protocolVersion` | Exact match against candidate interfaces |
| `transports[]` | Allowed transports |
| `endpointSources[]` | Allowed `RUNTIME` or `DECLARED` sources |
| `metadataSelector` | Endpoint metadata contains every exact key/value pair |

Values within one array are ORed; distinct fields are ANDed. A filter only
prunes one discovery result. It does not select another Agent version and does
not perform load balancing.

### 3.7 `Endpoint`

All operations reuse one `Endpoint` model:

| Field | Required | Semantics |
|---|:---:|---|
| `uri` | Yes | Complete absolute calling URI, at most 2048 characters |
| `transport` | Yes | Canonical transport; 1 to 64 `[0-9A-Za-z+-]` characters, for example A2A `HTTP+JSON` |
| `priority` | No | Lower is preferred; integer `0..2147483647`, default `0` |
| `weight` | No | Weight within a priority; number `0..10000`, default `1` |
| `metadata` | No | At most 32 flat string key/value entries |
| `healthy` | Effective value | Boolean, default `true`; Runtime reads use aggregate live health; Declared reads assume usability without probing. |
| `enabled` | Effective value | Boolean, default `true`; writable per Runtime contribution; Naming operational overrides take precedence. Discovery excludes disabled contributions. |

Context rules:

- Register MAY submit `healthy` and `enabled`; omission means true and explicit null is invalid for either flag. Bindings inherit Batch defaults as described in section 3.12; EndpointSet revision and observation time remain server-maintained.
- A `DECLARED` endpoint returns effective `healthy=true` and `enabled=true`. These values are not health-check observations and are not persisted in the version definition.
- A `RUNTIME` discovery endpoint MUST contain `healthy`.
- Deregister reads only `uri` and `transport`, the endpoint natural-key
  fields represented by the public object, and ignores other shared Endpoint fields. A returned Endpoint may be submitted directly. It is a publisher-client convenience
  command; a Nacos binding applies it to local desired state before sending a
  complete replacement batch.

Runtime endpoints do not use `endpointId`.

A discovery result uses the shared `Endpoint` and includes `bindings[] { runtimeVersion, versionRange }`. The field is absent
for `DECLARED` endpoints and is non-empty for every `RUNTIME` endpoint. It is
the sorted, de-duplicated union of enabled publisher bindings that made the
endpoint eligible for the current discovery target set. It exposes rollout
provenance without publisher identity or liveness timestamps.

### 3.8 Endpoint Natural Key And Normalization

The runtime endpoint natural key is:

```text
(namespaceId, agentName, protocol,
 normalizedHost(uri), effectivePort(uri), normalizedTransport)
```

Path, query, metadata, priority, and weight do not participate in identity.
Two endpoints in the same group cannot coexist only by using different paths.

Normalization rules:

- A URI contains a scheme and host and has an explicit or inferable effective
  port. `http` and `ws` infer port `80`; `https` and `wss` infer port `443`.
  Every other scheme requires an explicit port.
- A URI MUST NOT contain user-info or a fragment.
- Scheme and DNS host are lowercased; a DNS host uses an ASCII A-label.
- IPv4 and IPv6 use stable text forms.
- The output URI includes the effective port explicitly.
- Transport uses the Registry-accepted canonical value and is not
  automatically case-folded.
- Priority and weight are materialized as `0` and `1` before comparison.
- Metadata keys are sorted before comparison; map order does not affect
  equality.

### 3.9 `EndpointSet`

Declared and runtime sources share one object:

```text
EndpointSet {
  source = DECLARED | RUNTIME
  sourceRevision
  endpoints[] Endpoint
}
```

`source` determines the health source and runtime binding constraint. `AgentDiscoveryResult` does not
return `endpointSourceOrder`. The Registry emits `endpointSets[]` in the source
order declared by the selected Agent version and preserves the relative order
of remaining sources after filtering. A declared but currently empty source is
returned with `endpoints=[]` and a stable `sourceRevision`.

### 3.10 `AgentCallInterface` And `AgentDiscoveryResult`

```text
AgentDiscoveryResult
├── namespaceId / agentName / version / contentDigest
├── description? / tags?
└── callInterfaces[] AgentCallInterface
    ├── protocol / protocolVersion?
    ├── descriptorMediaType / nativeDescriptor
    └── endpointSets[]
        ├── source / sourceRevision
        └── endpoints[]
```

`AgentCallInterface` shares its Java type and containment with management, as defined by the
[Agent Management Spec](./agent-management-spec.md). This discovery projection omits management
and source-order fields and contains resolved endpoint sets; its schema constraints remain specific
to discovery.

Rules:

- `version` is the online exact version supplying definition metadata. For an
  omitted selector it is still the current latest version even though Runtime
  Endpoints can serve multiple online versions.
- One version has at most 16 calling interfaces. Protocols do not repeat.
- Calling interfaces retain their order in the Agent version definition.
- `nativeDescriptor` is any non-null JSON value.
- `descriptorMediaType` describes `nativeDescriptor`.
- `endpointSets[]` is authoritative for this discovery snapshot. Addresses
  inside `nativeDescriptor` MUST NOT override it.
- `description` and `tags` are the current Agent catalog values, including when selecting an
  older exact Version. They are independent of the selected Version's native descriptor.
  Description is optional and at most 2048 characters. Tags are optional, case-sensitive,
  unique, at most 32 items of 1..64 characters; no tags are represented as absent or null.
  These fields remain available when filtering produces empty calling interfaces.
- The result does not return displayName, iconUrl, provider, owner, scope, extensions, or
  publisher identity. Reuse the already loaded Agent metadata; no additional query is needed.

### 3.11 Digest And Revision

`contentDigest` identifies the complete immutable version content:

- It is `sha256:` followed by 64 lowercase hexadecimal characters.
- It covers ordered calling interfaces, `nativeDescriptor`, internal source
  order, and declared endpoints.
- It excludes status, latest, labels, management metadata, and runtime
  endpoints.
- A consumer compares the complete value and does not calculate it.

Each discovery projection has one `sourceRevision`, scoped by namespace,
Agent, definition version, protocol, source, and selector semantics:

- It is an opaque equality token. It cannot be ordered or compared across
  scopes.
- It changes when endpoint membership, URI, transport, priority, weight,
  public metadata, health, or returned Runtime binding provenance changes.
- Heartbeat time, publisher count, or an internal storage revision does not by
  itself require a change.
- An empty endpoint set still has a stable revision.
- A `DECLARED` set uses the Version `contentDigest`. A Nacos `RUNTIME` set uses
  `murmur3-x64-128-v1:<32 lowercase hex>` generated by the deterministic
  projection contract in the [Agent Storage Spec](agent-storage-spec.md).
  Consumers still treat both forms as opaque and do not calculate them.

### 3.12 Endpoint Batches

`AgentEndpointRegistrationBatch` contains:

```text
namespaceId / agentName / protocol
runtimeVersion? / versionRange?    # field-level defaults for each Endpoint
endpoints[]                       # 1..1000; each accepts one optional binding
```

Each submitted Endpoint has exactly one effective runtime binding. If `bindings` is
absent or null, inherit both fields from the Batch. Otherwise it MUST contain one
non-null item; an empty or multi-item list is invalid. Resolve fields independently:

```text
runtimeVersion = Endpoint.binding.runtimeVersion ?? Batch.runtimeVersion
versionRange   = Endpoint.binding.versionRange ?? Batch.versionRange
                 ?? exact(runtimeVersion)
```

Only absent/null means inherit; empty strings are invalid. Any supplied Batch default
must have valid syntax. The effective runtime version MUST exist and be contained by
the effective range. Do not materialize an exact Batch range before Endpoint overrides.
For example, overriding 1.0.0 with 2.0.0 inherits [1.0.0,2.0.0], but fails against
[1.0.0,2.0.0). With no Batch range, the override yields [2.0.0].

For one publisher and `(namespaceId, agentName, protocol)`, the array is the complete
desired Endpoint batch. Validate every resolved binding before atomically replacing
all previous endpoints. Different endpoints may carry different pairs. Input permits
one binding per Endpoint; query aggregation across publishers may return several.
SDK intent, partial deregistration and redo retain deep-copied effective bindings;
server HTTP and gRPC apply the same defaults even for callers without the Java SDK.
Pre-registration still does not require Agent or Version existence.

`AgentEndpointDeregistrationBatch` contains:

```text
namespaceId / agentName / protocol
endpoints[] { uri, transport }
```

`AgentEndpointDeregistrationBatch` is a logical command; language bindings need not define
a separate object. The Java SDK accepts agentName, protocol and List<Endpoint>, with namespace
supplied by the SDK instance. The publisher client removes the supplied natural keys
from its locally cached registration batch and registers the complete
remaining batch. When no Endpoint remains, it deregisters the whole publisher
publication for `(namespaceId, agentName, protocol)`. A Nacos server does not
perform a partial read-merge-write for this object.

## 4. Search

Search MUST:

1. return only visible, enabled Agents with at least one online version and a
   valid latest version;
2. apply `agentNameContains`, `tagsAll`, and `protocolsAny`;
3. sort by the original `agentName` in case-sensitive ascending ASCII order;
4. provide stable pagination for the same request and data snapshot;
5. return `totalCount`, `pageNumber`, `pagesAvailable`, and `pageItems`;
6. avoid loading or returning complete descriptors and endpoints.

`pageNo` defaults to `1`; `pageSize` defaults to `20` and is at most `100`.

Search reuses the shared Search Core defined by the
[AI Resource Search Spec](ai-resource-search-spec.md) and fixes the request to
`resourceType=agent`:

- `agentNameContains` maps to case-sensitive `LITERAL_CONTAINS`, where `%`,
  `_`, and the escape character are all literals;
- `tagsAll` maps to case-sensitive `EXACT_ALL`;
- `protocolsAny` maps to case-sensitive `EXACT_ANY`;
- different filter categories combine with AND, and filtering, visibility,
  and currentness checks all occur before totals and page truncation; and
- the complete online-Version catalog comes from the current Search document,
  while Runtime Endpoints, health, Publishers, and heartbeats enter neither the
  Search index nor its response.

`nacos.ai.rad.search.mode` selects `AUTO`, `INDEX`, or `SCAN`. `AUTO` and
`INDEX` use the shared index before and after Agent projection readiness. When
the generation is not READY, they return the current snapshot, whose total and
pages may be incomplete, and emit rate-limited diagnostics without logging
query content. `SCAN` explicitly selects the legacy compatibility path. An
index-call failure does not cause per-request fallback, and one request never
mixes the two paths. All three modes preserve this section's filtering,
ordering, visibility, and version-catalog semantics.

## 5. Discover

`AgentDiscoveryRequest` contains:

```text
namespaceId
reference: AgentReference
filter?: AgentDiscoveryFilter
```

The Registry performs Discover in this order:

1. Find `agentName` verbatim in the effective namespace.
2. Resolve one definition version using `version`, `label`, or latest.
3. Verify visibility, Agent enabled state, and definition-version online state.
4. Load calling interfaces in definition-version order. These interfaces are
   authoritative; protocols removed from latest metadata are not resurrected
   by an older Runtime publication.
5. Build the Runtime compatibility target set. When both `version` and `label`
   are absent it contains every current online version. Otherwise it contains
   only the exact resolved version, including explicit `label=latest`.
6. Retain runtime bindings whose `versionRange` contains at least one target
   version, and return the matching binding union on each endpoint.
7. Exclude `enabled=false` runtime instances and retain both
   `healthy=true` and `healthy=false` instances.
8. Aggregate matching contributions with the same public endpoint natural key.
9. Apply the optional filter.
10. Return a complete snapshot ordered by calling interface, source, priority,
   and stable natural key.

The fixed shapes for an empty filtered result are:

| Unmatched level | Result shape |
|---|---|
| `protocols` or `protocolVersion` | `callInterfaces=[]` |
| `endpointSources` | Keep the interface and return `endpointSets=[]` |
| `transports` or `metadataSelector` | Keep the endpoint set and return `endpoints=[]` |

A runtime endpoint with `healthy=false` remains in the result. Selecting only
healthy instances, applying priority and weight, and defining fallback when no
healthy instance exists are consumer concerns.

## 6. Watch

Watch uses the same public request and complete result as Discover, but its
wire Binding is an invalidation protocol rather than a business-data stream.

- A Consumer performs an authorized Discover before exposing its initial
  complete `AgentDiscoveryResult` to the application. `NOT_FOUND` may remain a
  bounded local pending intent so a later creation or publication can recover
  without changing the public Watch identity.
- The server records only authorized active Watch intent. A change producer
  marks the matching projection dirty; the transport coalesces repeated dirty
  marks before execution.
- A notification contains the Watch identity, an event type, and optionally an
  observed projection fingerprint. It MUST NOT contain an Agent descriptor,
  Endpoint, metadata, credential, or complete discovery result.
- After a notification, the Consumer executes the ordinary authorized
  Discover operation. Only that result may replace the local snapshot and
  reach an application listener.
- The Consumer compares the canonical fingerprint of the fetched complete
  result with its cached fingerprint. Equal fingerprints suppress the
  callback; different fingerprints atomically replace the cache and emit one
  complete replacement snapshot.
- A fingerprint is an equality token only. It is not a sequence number,
  authorization proof, replay cursor, or ordering guarantee. An A-B-A change
  may be coalesced when the final public projection is again A.
- Matching definition, label, runtime registration, update, deregistration,
  liveness, or visibility changes mark affected projections dirty. Internal
  changes that do not alter the public projection SHOULD NOT cause an
  application callback.
- A terminal server condition or a re-fetch result such as `NOT_FOUND`,
  `PERMISSION_DENIED`, `RESOURCE_EXHAUSTED`, or `CONFLICT` is delivered through
  the binding's unavailable/terminal path and never as stale business data. This ends
  the remote binding, not an accepted Java SDK subscription. SDK listeners only receive
  UNAVAILABLE for confirmed Discover target absence; other failures retry internally.
- Reconnect re-registers the complete current Watch intent. Lost, duplicated,
  stale, or cross-node notifications are safe because every accepted hint is
  followed by current-fact Discover and fingerprint comparison.

Nacos separates logical AI-resource invalidation from physical Storage
visibility. A committed Agent operation emits one payload-free resource hint
containing the namespace, resource type, logical name, `CREATE`/`UPDATE`/`DELETE`
operation, and whether Storage also changed. The hint is published locally and
best-effort to current cluster peers; it never carries resource bytes or an
authorization result and never changes the outcome of the committed operation.

An `AiResourceStorage` provider declares one of `STRONG`,
`EVENTUAL_WITH_NOTIFICATION`, or `EVENTUAL_WITHOUT_NOTIFICATION`. For source
compatibility, a provider that does not implement the added methods defaults to
`EVENTUAL_WITHOUT_NOTIFICATION`, and listener registration methods are no-op.
An eventually consistent provider with notification reports only that matching
resource-type content is locally visible; the callback is not a business event
and need not decode the logical resource identity. The built-in Nacos Config
provider maps its local Config visibility notification to this callback.

For Agent Watch, both the logical resource hint and the Storage visibility
callback enqueue the same node-local, delayed, coalescing Projection refresh.
That refresh is memory-only: it MUST NOT create an `ai_resource_task` row or any
other durable task. Callback-before-hint, hint-before-callback, duplicates, and
separated delivery windows are therefore safe. A premature refresh may still
read the old current fact, while the later signal refreshes it again; equal
fingerprints suppress an application callback. Periodic active-Projection
reconciliation repairs a missed cluster hint or a provider without Storage
notification. Runtime Endpoint invalidation continues to follow Naming's
converged Service-change events.

The canonical Watch key contains the effective `namespaceId`, normalized
`AgentReference`, normalized filter, and caller-owned subscription identity.
Visibility is an authorization decision and is not part of the projection key
or fingerprint input.

Watch implementations MUST provide a correlatable operational log chain. The
Consumer records subscription creation and removal, the selected Binding,
received hints, Discover refresh outcome, and unavailable transitions. The
Server records admission or rejection, the authorized request shape, change
fanout or initial-subscription trigger, delivery result, duration, and available
subscriber identity such as client ID and remote address. A gRPC delivery result
distinguishes ACK success, ACK failure, and timeout; an HTTP long-poll result
distinguishes changed response, timeout, and cancellation because HTTP has no
separate Watch ACK. Implementations use a stable digested correlation token for
Watch identities and abbreviate fingerprints. Logs MUST NOT contain descriptors,
Endpoint contents, credentials, raw metadata selector values, or other business
payload. Request admission, lifecycle, and successful changed delivery use info;
routine unchanged completion details and successful timeouts SHOULD remain at
debug level, while capacity, transport, timeout, and delivery failures use
warning.

The Nacos Watch binding uses fingerprint format
`sha256-canonical-json-v1:<64-lowercase-hex>`. The digest input is the complete
public `AgentDiscoveryResult` after effective defaults are materialized and
canonical JSON is produced. Public array order defined by this specification
is preserved; object/map keys are sorted. Internal owner, connection,
heartbeat, task, and timestamp fields are excluded.
Description and tags participate in this fingerprint. Tags are sorted by their string values
for canonical comparison, so reordering the same set does not emit a callback. Absent and null
have the same meaning. Agent metadata changes use existing resource invalidation and only notify
when the public projection changes; they do not change contentDigest or Endpoint sourceRevision.
The 0.5.0 metadata extension leaves the fingerprint of a result with both fields absent unchanged.

## 7. Register And Deregister

### 7.1 Validation And Pre-registration

Register verifies:

- request structure, endpoint constraints, authorization, and capacity;
- valid `runtimeVersion` and `versionRange`, with the runtime version contained
  in the range;
- no duplicate natural key in one batch;
- the request does not submit or overwrite `protocolVersion`.

Register validation is limited to the submitted complete batch. It does not
scan other publishers or reserve a natural Endpoint key before writing.

Register does not require the Agent, the runtime version, a range boundary, a
version within the range, or a corresponding calling interface to exist. It
therefore supports endpoint pre-registration.

Pre-registration creates only a runtime publication. It does not implicitly
create an Agent, version, or calling interface and does not enter ordinary
Discover early. Discover still requires a visible and enabled Agent, an online
target version, and a calling interface that allows the `RUNTIME` source. It
uses the target version's descriptor and `protocolVersion`.

Agent and version definitions do not own publication lifecycle. Creating,
publishing, taking offline, or deleting a definition changes only the
discovery projection. Register, Deregister, and publisher liveness manage the
publication itself.

### 7.2 Batch, Idempotency, And Atomicity

One registration batch is the complete desired publication for one publisher
and:

```text
(namespaceId, agentName, protocol)
```

Batch `runtimeVersion` and `versionRange` are optional defaults. Each Endpoint carries
one resolved pair; neither field adds a publication identity or server-managed binding group.

Rules:

- The binding validates all endpoints before atomically applying one complete
  batch for the current publisher and publication identity.
- Register replaces the previous batch; omitted endpoints are removed.
- Repeating identical content for the same publisher succeeds without a
  change.
- A changed Endpoint field, runtime Version, or range is expressed by replacing
  the complete batch.
- A duplicate natural key within one batch rejects the whole batch.
- The publisher client serializes changes to its local desired batch. Partial
  Deregister and Version replacement calculate the new batch locally and use
  Register for the replacement.
- When the desired batch becomes empty, the binding removes the current
  publisher's whole publication for the service.
- Deregistering a missing local contribution succeeds without a remote change.

A single-endpoint operation uses an `endpoints[]` of length one; RAD does not
define separate single-item commands.

The Nacos server path is a data-structure adapter over Naming. It transforms
the complete Endpoint batch into Naming Instances and invokes Naming batch
registration or whole-publication deregistration. It does not read the prior
publisher payload, incrementally merge it, add an Agent service lock, or scan
other publishers during a write. The admission path counts Runtime Endpoint
entries across only the current publisher Client's complete Agent publication
batches. It evaluates the pre-operation entry count together with the existing
and requested target-batch sizes. That soft-watermark check and the Naming
batch replacement are serialized for the same Client.

### 7.3 Naming Publication And Multiple Publishers

The publisher transport supplies an opaque identity and liveness semantics.
The identity does not enter discovery results.

Each publisher contributes at most one complete batch to one
`(namespaceId, agentName, protocol)` Naming service. Every Endpoint in that batch
carries one singular `runtimeVersion` and `versionRange` pair; pairs may differ
between Endpoints and publishers. The Nacos read path loads the complete internal
Service projection from Naming `ServiceStorage`, retains contributions whose
range matches the target Version, and aggregates query-time bindings by public
Endpoint natural key. Agent code does not directly walk the Naming client
index.

Contributions visible after AP convergence that project to the same public
Endpoint MUST agree on canonical URI, transport, priority, weight, and
metadata. Registration does not perform a cross-publisher write-time scan.
When a converged `ServiceStorage` projection contains conflicting payloads, the
affected read or Watch reports `CONFLICT` rather than selecting an
arbitrary value. Removing either conflicting publication restores the
projection after normal Naming convergence. Health is aggregated across
matching active contributions:

- at least one healthy contribution produces `healthy=true`;
- all contributions unhealthy produces `healthy=false`;
- removing one publisher removes only its contributions;
- a publisher-count change that leaves the public endpoint unchanged does not
  change `sourceRevision`.

## 8. Ordering And Capacity

Calling interfaces use version-definition order. Endpoint sets use declared
source order. Endpoints sort by ascending priority and then stable natural key.
Health does not change order, and weight does not participate in Registry
sorting.

One version has at most 16 calling interfaces. One declared endpoint set has at
most 64 endpoints. One runtime endpoint set and one endpoint batch each have at
most 1000 endpoints. The online-version list has no separate product limit and
follows the response-size rule in Section 3.4.

One publisher Client has a soft watermark of 100 Runtime Endpoint publication
entries by default. The watermark is configured by
`nacos.ai.rad.capacity.publication.max-publications-per-client` in the server
`application.properties`. Admission evaluates the Client's current entry count
before one complete registration batch. When that count is below the
watermark, the whole validated batch is accepted atomically even if its final
count crosses the watermark. Once the Client is at or above the watermark,
equal-size or shrinking replacement of an existing
`(namespaceId, agentName, protocol)` batch remains allowed, while a new batch
or growing replacement is rejected atomically with `RESOURCE_EXHAUSTED`; no
partial Naming publication is created. Removing Endpoint entries or
disconnecting the owner reduces the observed count.

## 9. Binding Profiles

A binding advertises the profiles and optional capabilities it supports:

| Profile or capability | Required operations |
|---|---|
| Consumer profile | `Search`, `Discover` |
| Publisher profile | `Register`, `Deregister` |
| Watch capability | `Watch` |

A conforming binding implements at least one profile. Watch is optional at the
RAD core level. Nacos advertises server-aware Watch separately from base RAD
support. Its gRPC binding maintains single-resource Watch intent and sends
fingerprint change hints over the connection. Its HTTP binding carries the
caller's complete current Watch set in one request-scoped batch long-poll and
returns changed caller item identifiers only. Both bindings require the client
to execute Discover before updating application state. Local periodic Discover
remains a compatibility fallback and does not advertise server Watch support.

## 10. Error Semantics

A binding maps these abstract categories to its concrete response model:

| Category | Typical case |
|---|---|
| `INVALID_ARGUMENT` | Invalid field, mutually exclusive fields, duplicate natural key, invalid range, or runtime version outside its range |
| `NOT_FOUND` | Discover target is absent, invisible, disabled, or not online; watched target later disappears |
| `PERMISSION_DENIED` | Caller cannot operate in the target namespace |
| `RESOURCE_EXHAUSTED` | Endpoint or publication capacity is full, or a complete response exceeds a binding limit |
| `CONFLICT` | Converged runtime contributions contain incompatible payloads for one natural Endpoint key |
| `UNSUPPORTED_CAPABILITY` | Binding does not support the requested operation |
| `UNAVAILABLE` | Registry cannot currently read Naming state or apply a write |

An invisible resource and a nonexistent resource both appear as `NOT_FOUND`
to prevent visibility side channels. An empty filter result is not an error and
uses the shapes in Section 5.

## 11. Security

The Registry performs namespace and permission checks before every operation.
Search, Discover, and Watch also apply resource visibility. Register does not
skip authorization when the Agent definition is absent. Publisher identity is
not a credential.

The gRPC binding authorizes each Subscribe and revalidates authorization when
re-establishing connection-owned state. The first HTTP batch-long-poll binding
accepts only one effective namespace per request, performs request-level AI
read authorization, and does not provide per-item multi-resource fine-grained
authorization. It therefore returns only opaque changed item identifiers. In
both bindings, the subsequent Discover is the mandatory resource-visibility
and content authorization boundary; a hint never authorizes content access.

Descriptors, URIs, and metadata are untrusted input and MUST NOT store
plaintext credentials. Discovery results MUST NOT expose connection ownership,
publisher identity, heartbeat data, or internal routing information. Endpoint
metadata MUST NOT use Nacos-reserved internal keys.


HTTP Watch also rechecks each retained projection's read visibility using the captured
non-secret owner identity at initial comparison and asynchronous reconciliation. A denied
or uncertain owner produces only the corresponding opaque changed item id, even when the
shared content fingerprint is unchanged. The subsequent Discover decides the actual error
or content. Eligibility is never written into the shared projection or fingerprint, and an
eligible reader with the same fingerprint can continue waiting. This preserves the
request-level HTTP authorization boundary while preventing stale private content from
remaining silently cached after a visibility change.

## 12. Schema And Evolution

RAD, the Watch binding, Agent management, and Agent Artifact use the same
public contract release version, `0.5.0`. Their companion schemas and
cross-schema references MUST select this release together. Public schemas use
stable paths without version directories; historical revisions are retained in
Git. Reproducible validation MUST resolve the complete schema set from one
pinned Git tag or commit. Artifact payload `schemaVersion` and internal storage
versions retain their independent meaning.

The normative domain companion is the
[RAD 0.5.0 JSON Schema](../../schemas/ai/rad/rad-protocol.schema.json).
The experimental Nacos transport envelopes are defined separately by the
[RAD Watch Binding 0.5.0 JSON Schema](../../schemas/ai/rad/watch/rad-watch-binding.schema.json)
and do not extend the immutable RAD root-message set. Both use JSON Schema
Draft 2020-12. Ordinary objects use strict property sets; only metadata maps
and `nativeDescriptor` are open content. Schema defaults are annotations;
implementations materialize effective values.

Adding a field, changing `required`, widening a union, or changing an enum
requires a new RAD protocol version. Domain validation additionally verifies
SemVer, version/label exclusivity, reserved labels, endpoint natural keys,
source/health conditions, range boundaries, ordering, runtime-version
containment, batch atomicity, and capacity. JSON Schema validates only the
coarse syntax of a version-range string and does not replace domain validation.

## 13. Examples

### 13.1 Discover Request

```json
{
  "namespaceId": "public",
  "reference": {"agentName": "Order Agent", "label": "latest"},
  "filter": {
    "protocols": ["a2a"],
    "transports": ["JSONRPC"],
    "endpointSources": ["RUNTIME", "DECLARED"],
    "metadataSelector": {"zone": "cn-hangzhou-h"}
  }
}
```

### 13.2 Discover Result

```json
{
  "namespaceId": "public",
  "agentName": "Order Agent",
  "version": "1.0.6",
  "contentDigest": "sha256:1111111111111111111111111111111111111111111111111111111111111111",
  "callInterfaces": [{
    "protocol": "a2a",
    "protocolVersion": "1.0",
    "descriptorMediaType": "application/json",
    "nativeDescriptor": {"name": "Order Agent", "version": "1.0.6"},
    "endpointSets": [{
      "source": "RUNTIME",
      "sourceRevision": "murmur3-x64-128-v1:0123456789abcdef0123456789abcdef",
      "endpoints": [{
        "uri": "https://10.0.0.8:8443/a2a",
        "transport": "JSONRPC",
        "priority": 0,
        "weight": 1,
        "metadata": {"zone": "cn-hangzhou-h"},
        "healthy": true,
        "bindings": [{
          "runtimeVersion": "1.0.6",
          "versionRange": "[1.0.0,2.0.0)"
        }]
      }]
    }, {
      "source": "DECLARED",
      "sourceRevision": "sha256:1111111111111111111111111111111111111111111111111111111111111111",
      "endpoints": []
    }]
  }]
}
```

### 13.3 Register Request

```json
{
  "namespaceId": "public",
  "agentName": "Order Agent",
  "runtimeVersion": "1.0.6",
  "versionRange": "[1.0.0,2.0.0)",
  "protocol": "a2a",
  "endpoints": [{
    "uri": "https://10.0.0.8:8443/a2a",
    "transport": "JSONRPC",
    "metadata": {"zone": "cn-hangzhou-h"}
  }]
}
```

### 13.4 Deregister Request

```json
{
  "namespaceId": "public",
  "agentName": "Order Agent",
  "protocol": "a2a",
  "endpoints": [{
    "uri": "https://10.0.0.8:8443/a2a",
    "transport": "JSONRPC"
  }]
}
```

This is the application-facing SDK command. The SDK removes the natural key
from its cached batch and sends the complete remaining Register request. If
the remaining batch is empty, the Nacos binding sends a whole-publication
deregistration for `namespaceId`, `agentName`, and `protocol`.

### 13.5 AG-UI HTTP/SSE Declared Endpoint

The Console AG-UI preset uses `protocol=ag-ui` and `transport=HTTP+SSE`. A
consumer can therefore select the interface and transport with a Discover filter
such as `{ "protocols": ["ag-ui"], "transports": ["HTTP+SSE"] }`. Its
`AgentCallInterface` definition contains:

```json
{
  "protocol": "ag-ui",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "url": "https://agents.example.com/support/run"
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"],
  "endpointSets": [{
    "source": "DECLARED",
    "endpoints": [{
      "uri": "https://agents.example.com/support/run",
      "transport": "HTTP+SSE"
    }]
  }]
}
```

The full `/support/run` path is preserved in both the descriptor and Endpoint.
After Discover, an AG-UI client can use that returned URI directly. `HttpAgent`
prepares the `RunAgentInput`, sends it as an HTTP POST JSON body with
`Accept: text/event-stream`, and exposes the response as AG-UI events:

```ts
import { HttpAgent } from "@ag-ui/client";

const endpoint = result.callInterfaces[0]?.endpointSets
  ?.find((set) => set.endpoints.length > 0)
  ?.endpoints[0];
if (!endpoint) {
  throw new Error("No available AG-UI endpoint discovered");
}
const agent = new HttpAgent({ url: endpoint.uri });
agent.subscribe({
  onEvent: ({ event }) => console.log(event.type),
});
await agent.runAgent({ tools: [] });
```

This example covers only HTTP/SSE. Other AG-UI transports require their own
protocol and transport mapping.

### 13.6 OpenAI-compatible Chat Completions

Publish version `1.0.0` of Agent `support` in `public` with the following
[Console binding](./agent-management-spec.md#54-openai-compatible-chat-completions-console-binding).
Replace the example URL with a trusted deployment you control.

```json
{
  "protocol": "openai-chat-completions",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "url": "https://gateway.example.com/team-a/v1/chat/completions",
    "model": "support-bot",
    "streaming": true
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"],
  "endpointSets": [{
    "source": "DECLARED",
    "endpoints": [{
      "uri": "https://gateway.example.com/team-a/v1/chat/completions",
      "transport": "HTTP"
    }]
  }]
}
```

Discover with `filter.protocols=["openai-chat-completions"]`. The HTTP binding
uses the singular query parameter `protocol`. An optional `transport=HTTP`
filter matches both response modes. Check `nativeDescriptor.streaming` for
streaming support.

```http
GET /nacos/v3/client/ai/agents?namespaceId=public&agentName=support&version=1.0.0&protocol=openai-chat-completions
```

In this Node.js example, `result` is the response's `data`. The descriptor retains
the original URL. Use the first healthy endpoint in discovery order for both
POSTs, including its canonical port and full path. If the descriptor omits
`model`, the caller can set `CHAT_MODEL` if the deployment requires one.
The example sends a second, streaming request only when the deployment
explicitly advertises support. Only send caller-managed
credentials to a trusted endpoint.

```js
const chatInterface = result.callInterfaces.find(item => item.protocol === "openai-chat-completions");
const endpoint = chatInterface?.endpointSets.flatMap(set => set.endpoints)
  .find(item => item.transport === "HTTP" && item.enabled && item.healthy);
if (!endpoint) throw new Error("No available Chat Completions endpoint");

const { model = process.env.CHAT_MODEL, streaming } = chatInterface.nativeDescriptor;
const messages = [{ role: "user", content: "Hello" }];
async function chat(body) {
  const response = await fetch(endpoint.uri, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body)
  });
  if (!response.ok) throw new Error(`HTTP ${response.status}`);
  return response;
}

const reply = await chat({ model, messages });
console.log(await reply.json());
if (streaming === true) {
  const response = await chat({ model, messages, stream: true });
  for await (const chunk of response.body.pipeThrough(new TextDecoderStream())) {
    process.stdout.write(chunk);
  }
}
```

### 13.7 ACP Registry Descriptor and Declared Endpoint

The Console ACP preset uses `protocol=agent-client-protocol`. A consumer can
select the interface with a Discover filter such as
`{ "protocols": ["agent-client-protocol"] }`. A stdio-only imported registry
entry has no callable declared Endpoint: its distribution metadata stays inside
`nativeDescriptor.registry`, and Discover returns an empty `DECLARED` set
instead of inventing an Endpoint from archive or package URLs.

```json
{
  "protocol": "agent-client-protocol",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "registry": {
      "id": "acme.research",
      "name": "Acme Research",
      "version": "1.2.3",
      "distribution": {
        "npx": {
          "package": "@acme/research@1.2.3",
          "args": ["acp"]
        }
      }
    }
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"]
}
```

When the publisher explicitly configures a remote ACP transport, the descriptor
adds `remote` and the adapter derives exactly one declared Endpoint from that
pair. `protocolVersion` is the optional ACP wire-protocol version and is
independent of the registry entry `version` (the agent release).

```json
{
  "protocol": "agent-client-protocol",
  "protocolVersion": "0.1.0",
  "descriptorMediaType": "application/json",
  "nativeDescriptor": {
    "registry": {
      "id": "acme.research",
      "name": "Acme Research",
      "version": "1.2.3",
      "distribution": {
        "npx": {
          "package": "@acme/research@1.2.3",
          "args": ["acp"]
        }
      }
    },
    "remote": {
      "uri": "https://agents.example.com/acp/v1",
      "transport": "HTTP+JSON"
    }
  },
  "endpointSourceOrder": ["DECLARED", "RUNTIME"],
  "endpointSets": [{
    "source": "DECLARED",
    "endpoints": [{
      "uri": "https://agents.example.com/acp/v1",
      "transport": "HTTP+JSON"
    }]
  }]
}
```

Remote configuration is explicit: both `uri` and `transport` are required
together, no default transport is assumed, and only the provided remote URI
becomes the declared Endpoint. Archive URLs and package names from
`distribution` never become callable Endpoints. A consumer filters by protocol
and either uses the discovered declared Endpoint or starts the distribution
locally from `nativeDescriptor.registry`:

```ts
const callInterface = result.callInterfaces.find(
  (item) => item.protocol === "agent-client-protocol",
);
if (!callInterface) {
  throw new Error("No ACP Agent Call Interface discovered");
}
const declaredEndpoint = callInterface.endpointSets
  ?.find((set) => set.source === "DECLARED")
  ?.endpoints[0];
if (declaredEndpoint) {
  // Connect over the explicitly configured remote transport.
  console.log(declaredEndpoint.uri, declaredEndpoint.transport);
} else {
  // Stdio-only: start the local agent from the registry distribution.
  console.log(callInterface.nativeDescriptor.registry.distribution);
}
```

Credential values and request headers are client configuration and MUST NOT be
stored in the registry entry, `remote`, or Endpoint metadata. See the
[ACP Registry format](https://github.com/agentclientprotocol/registry/blob/main/FORMAT.md)
and [ACP transports](https://agentclientprotocol.com/protocol/transports).

Java binding: the shared Agent/RAD package, abstract field bases and concrete model boundaries
follow [Agent API Spec — Java model binding](./agent-api-spec.md#java-model-binding).
This organization does not rename protocol/schema concepts or change storage and discovery semantics.

## Endpoint Consolidation Acceptance

Runtime registration and complete replacement accept reported healthy and enabled. Resolve one input binding per Endpoint using Batch defaults; observations and revisions remain server-maintained. Use the effective Endpoint defaults defined above; preserve required RUNTIME output health/bindings, the three-level structure, and Watch comparison semantics. Update input schemas and SDK/HTTP/gRPC validation together.

The shared models and schemas follow the agreed endpoint contract. See the [endpoint test plan](../../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_TEST_PLAN.md) for field policies, fixtures, 16 acceptance groups, and known gaps. The acceptance ledger distinguishes planned scenarios from executed tests.


### Java Request Context Mapping

Complete logical Search/Register requests and their schemas still include namespaceId.
The Java business model represents only business fields; combine it with HTTP parameters
or the gRPC envelope to form the complete logical request. Schema validation must compose
both parts with exactly one effective namespace, without relaxing the protocol constraint.

### Annotation-independent Agent JSON models

Agent models do not carry Jackson inclusion or ignore annotations. Optional reference fields follow the selected serializer: omission and explicit null both mean absent; unknown non-null management fields remain forbidden in discovery/search views. The four Endpoint scalars always have effective values (priority=0, weight=1, healthy=true, enabled=true); lower priority sorts first. AgentVersionInfo exposes onlineCnt() (zero when absent) and latestVersion() (null when absent) only as Java helpers, never extra JSON properties. Endpoint has no state property. Console derives DISABLED when enabled=false, otherwise UNHEALTHY when healthy=false, otherwise AVAILABLE. This adds no fingerprint component.

The nativeDescriptor value remains parsed JSON, not a raw string. This change preserves the existing serializer policy, including filtering null object members during definition storage; it does not promise byte-for-byte preservation of arbitrary protocol JSON. Discovery fingerprints are computed from the stored/read-back descriptor and canonical semantic fields, not transport JSON property order.

Registration preserves disabled contributions for management reads. Discovery excludes each disabled contribution before aggregating health and bindings, so another publisher can keep the same natural endpoint discoverable. Complete replacement can re-enable a contribution. Heartbeats do not overwrite enabled; existing Naming operational overrides retain priority. Endpoint.state and RuntimeEndpointState are removed.

Definition endpointSourceOrder MUST contain both DECLARED and RUNTIME exactly once. It is a recommendation, not a source allow-list. Without a source filter, Discover and Watch return both sets in definition order, retaining empty sets. A source filter MAY select one source; selecting both preserves definition order regardless of filter order. An explicitly selected empty RUNTIME set MUST NOT be replaced by DECLARED addresses.

Public Endpoint metadata uses `__nacos.agent.endpoint.protocolVersion__` (nonempty printable ASCII, at most 64 characters) and `__nacos.agent.endpoint.tenant__` (at most 256 characters, including an explicit empty string) for A2A compatibility. Effective values participate in Runtime source revision and discovery fingerprints. These reuse the historical Nacos-owned keys. Only these two reserved keys are accepted in Endpoint metadata; other control keys remain forbidden. Invalid Endpoint input is rejected.

## Java SDK initialization delivery

Native Java `subscribeAgent` returns void and supplies current state and later changes
through the same Listener, as specified in [Agent API](../ai/agent-api-spec.md).
The existing Subscribe fingerprint comparison and first HTTP long-poll comparison close
the Discover-to-Watch window. No wire fields or server behavior change. Local notification
sequencing must prevent a stale initialization from following a newer delivered state.

### Java SDK Watch lifetime

A wire termination (including migration rejection 50105) ends that remote binding,
not the accepted Java SDK subscription. The SDK retains intent and confirmed data
and retries under normal authorization and quota. Only authorized Discover target
absence produces SDK UNAVAILABLE; other failures stay internal. Legacy A2A retains
its complete-card callbacks and empty-push protection, without lifecycle callbacks.
