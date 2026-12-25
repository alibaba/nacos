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

# Agent Management Spec

This document defines the protocol-neutral Agent management model for Nacos AI
Registry. It refines the [AI Resource Model Spec](ai-resource-model-spec.md),
the [AI Resource Lifecycle Spec](ai-resource-lifecycle-spec.md), and the
[Naming specs](../naming/README.md).

This is the normative target contract for the Agent model migration. A server
or SDK must not advertise this contract until the corresponding behavior is
implemented. Before that capability is advertised, the current
[A2A Agent Spec](a2a-agent-spec.md) remains the runtime contract.

## 1. Scope And Boundaries

The model separates three facts with different lifecycles:

```text
Agent
  1 --- N AgentVersion
             1 --- N AgentCallInterface
                         1 --- N DECLARED Endpoint

Runtime publisher --- N RUNTIME Endpoint
RUNTIME Endpoint --- versionRange match ---> AgentVersion + AgentCallInterface
```

| Fact | Responsibility | Fact source |
| --- | --- | --- |
| `Agent` | Stable identity, catalog metadata, ownership, visibility, and version governance. | `ai_resource` |
| `AgentVersion` | One versioned calling definition, mutable only while it is a draft. | `ai_resource_version` and AI Storage |
| `AgentCallInterface` | One protocol binding and its declared addresses. | `AgentVersionContent` |
| `RuntimeEndpoint` | A live publisher's callable address and compatible version range. | Naming runtime state |

A2A is the first protocol adapter. The common Agent model must not contain a
union of A2A-specific capability, skill, security, task, or message fields.
Those fields remain in the protocol-native descriptor.

This spec does not define MCP resources or actual remote invocation. Nacos
returns calling metadata; it does not proxy Agent messages, tasks, sessions,
streams, retries, or credentials. Search, Discover, Watch, and runtime
publication wire objects are defined by the
[RAD Protocol Spec](rad-protocol-spec.md). Runtime publication ownership,
physical storage, Naming mapping, codecs, and revision algorithms are defined
by the [Agent Storage Spec](agent-storage-spec.md).

## 2. Identity And Validation

### 2.1 Agent Identity

The canonical Agent identity is:

```text
namespaceId + resourceType=agent + agentName
```

`agentName` is the public `resourceName` and has these rules:

- it contains 1 to 64 printable ASCII characters in the inclusive range
  `U+0020..U+007E`;
- it contains at least one non-space character;
- it is stored exactly as submitted and is case-sensitive;
- the server must not trim, lowercase, slug, or otherwise rewrite it; and
- it is immutable after creation.

`displayName` is an optional Unicode presentation field. A presentation layer
must use `agentName` when `displayName` is absent or blank. `displayName` never
participates in identity, authorization, storage keys, or endpoint matching.

Exact lookup compares the original `agentName`. Filter semantics belong to the
corresponding API binding: RAD Search uses literal substring matching, while
the initial Admin list reuses the shared AI Resource fuzzy-name query and does
not add an Agent-specific persistence operator.

### 2.2 Version Identity

An Agent Version identity is:

```text
namespaceId + resourceType=agent + agentName + version
```

`version` uses `MAJOR.MINOR.PATCH[-PRERELEASE]` and is at most 64 characters:

- `MAJOR`, `MINOR`, and `PATCH` are `0` or a positive integer without a
  leading zero;
- `PRERELEASE` contains one or more dot-separated `[0-9A-Za-z-]+`
  identifiers, and a numeric-only identifier has no leading zero;
- build metadata introduced by `+` is not accepted;
- the original value is stored and compared case-sensitively; and
- all Agent write paths, including compatibility facades, apply these rules.

Version precedence compares major, minor, and patch numerically. A release is
higher than its prerelease. Prerelease identifiers are compared from left to
right: numeric identifiers use numeric order and are lower than non-numeric
identifiers; non-numeric identifiers use case-sensitive ASCII order; a longer
otherwise-equal sequence is higher.

Version labels match `[A-Za-z0-9][A-Za-z0-9._-]{0,63}` and are
case-sensitive. `latest` is reserved for the server-managed pointer; it cannot
be created, replaced, or removed through a custom-label write.

### 2.3 Endpoint Identity

DECLARED and RUNTIME sources use the same `Endpoint` value object. Within one
Agent protocol group, its natural identity is:

```text
(namespaceId, agentName, protocol,
 normalizedHost(uri), effectivePort(uri), normalizedTransport)
```

There is no public `endpointId`. URI path, query, metadata, priority, and
weight do not participate in identity and may be updated by the same publisher.

## 3. Agent Resource

The Agent resource contains the following fields:

| Field | Required | Meaning |
| --- | :---: | --- |
| `namespaceId` | Yes | Nacos namespace isolation boundary; 1 to 128 `[A-Za-z0-9_-]` characters. |
| `agentName` | Yes | Stable public identity. |
| `displayName` | No | Unicode presentation name. |
| `description` | No | Catalog description. |
| `iconUrl` | No | Catalog icon URI. |
| `provider` | No | Provider `name` and `url`; this is not the management owner. |
| `tags[]` | No | Public catalog tags; RAD Search applies exact matching. |
| `extensions` | No | Namespaced `Map<String, JsonValue>` for public Agent-level extensions. |
| `status` | Yes | `enable` or `disable`. |
| `owner` | Yes | Management owner. |
| `scope` | Yes | Shared visibility scope; `PUBLIC` or `PRIVATE` by default, with plugin extensions as defined by the visibility spec. |
| `versionInfo` | Read-only | editingVersion, reviewingVersion, complete labels and onlineVersions[]. |
| `metaVersion` | Read-only | Monotonic metadata revision shared with the AI Resource model. The initial Agent Admin API does not expose a conditional-write parameter. |
| `createTime`, `updateTime` | Read-only | Audit timestamps. |

The following invariants apply:

- Agent metadata does not embed protocol descriptors, endpoints, health state,
  or complete version history.
- `tags` is the only public generic classification list in this version.
- `extensions` does not affect identity, authorization, version selection,
  endpoint selection, or default search. It must not contain credentials or
  server-internal state.
- Updating catalog or extension fields advances `metaVersion` but does not
  create an Agent Version.
- A protocol adapter may initialize missing catalog fields from a native
  descriptor only when the Agent is first created. Later descriptor updates
  do not overwrite independently governed Agent metadata.

`versionInfo.onlineVersions[]` uses the catalog projection of AgentVersionSummary, containing
version, labels[] and protocols[]. Resolve latest from labels["latest"] and derive the count from
the online list. The complete label map may retain non-online targets; entries project online
labels only. Public models no longer contain a parallel versionCatalog or a separate onlineCnt.
Explicit converters preserve the internal version_info and ext.versionCatalog storage formats;
do not replace them by serializing the public DTO directly.

## 4. Agent Version And Lifecycle

### 4.1 Version Metadata And Content

An Agent Version exposes this metadata:

| Field | Required | Meaning |
| --- | :---: | --- |
| `namespaceId`, `agentName`, `version` | Yes | Exact version identity. |
| `status` | Yes | Shared AI Resource version status. |
| `publishPipelineInfo` | Read-only | Serialized review Pipeline execution and outcome; omitted before a Pipeline execution exists. |
| `callInterfaces[]` | Yes | Ordered protocol bindings; at least one. |
| `author` | No | Version author. |
| `changeDescription` | No | Version change description. |
| `contentDigest` | Read-only | SHA-256 digest of the persisted Version content bytes. |
| `createTime`, `updateTime` | Read-only | Audit timestamps. |

The complete storage payload is one `AgentVersionContent` object:

```text
AgentVersionContent
  kind = AgentVersionContent
  schemaVersion = 1
  callInterfaces[]
```

The server serializes the validated object once as UTF-8 JSON. The same bytes
are persisted, counted as `size`, and hashed as
`sha256:<lowercase hex>`. Reads validate the digest against the bytes returned
by AI Storage without reserializing the object. Storage normalization and
validation rules are defined by the [Agent Storage Spec](agent-storage-spec.md).

### 4.2 Lifecycle Rules

Draft creation is the common entry for both Resource and Version creation:

- if the Agent metadata does not exist, creating a draft also creates the
  `ai_resource` metadata. The first draft must contain direct
  `callInterfaces`; `basedOnVersion` is invalid because no source Version can
  belong to the absent Agent. Optional catalog metadata is initialized from
  the same request. The server derives enabled status, current owner, and
  default scope (`PUBLIC` with the built-in visibility policy). Creation requests
  do not expose scope. The independent scope operation can make a draft private
  before publication. An equivalent first-draft retry preserves the stored owner
  and scope. When the request context has no identity, such as while
  authentication is disabled, the server uses `nacos` as the owner;
- if the Agent metadata exists, draft creation follows the normal editing-slot
  rule and accepts either direct content or one exact source Version. Catalog
  metadata belongs to the Agent update lifecycle and is not accepted on a
  subsequent draft request.

There is no independent metadata-only or `createAgent` operation in this
version. Both first and subsequent draft creation return an
`AgentVersionDetail`.

Agent Versions use the shared lifecycle:

| Status | Content mutable | Available to ordinary RAD discovery |
| --- | :---: | :---: |
| `draft` | Yes | No |
| `reviewing` | No | No |
| `reviewed` | No | No |
| `online` | No | Yes |
| `offline` | No | No |

`ai_resource_version.status` is the lifecycle fact source.
`publishPipelineInfo` records review execution and outcome only.

One Agent may have at most one editing version and one reviewing version.
Content becomes frozen when a draft enters reviewing. Reviewed, online, and
offline content must not be updated in place. This version of the contract does
not provide a forced same-version content replacement operation.

`latest` is a server-managed label and must always point to an online version.
The following Agent-specific rules refine the common AI lifecycle rule:

- every successful standard publish or online transition makes its target
  Version `latest`;
- legacy A2A publication with `setAsLatest=false` is the only exception in the
  initial release and preserves the current valid `latest`;
- publishing the first online Version establishes `latest` even through that
  compatibility path;
- deleting or offlining the current `latest` selects the SemVer-greatest
  remaining online Version;
- removing the last online Version removes `latest`; and
- deleting or offlining an online Version other than the current `latest` does
  not trigger recalculation.

Whenever online status or labels change, the server must rebuild
`versionCatalog` as one logical update.
When at least one online version exists, exactly one valid `latestVersion` must
exist and must occur in `onlineVersions`.

Agent metadata, Agent Version definitions, and Runtime Endpoints do not own one
another's lifecycle. Deleting or disabling an Agent definition changes its
read projection but does not delete still-live runtime publisher state.

An Agent catalog Search document is rebuildable derived state, not another
fact source. The following successful commits schedule one coalesced
`search_index` task by `(namespaceId, agent, agentName)`: Agent creation,
directory metadata or governance updates, Version publish/online/offline/delete,
common-latest or custom-label changes, canonical definition changes through the
legacy A2A facade, and Agent deletion. The task re-reads current facts and
projects common latest plus the complete online-Version catalog; consecutive
changes advance only the task revision.

Runtime Endpoint registration/deregistration, Publisher heartbeat, health
state, and Runtime revision do not schedule this task and never enter the Agent
catalog index. Scheduling failure does not roll back an already successful
Agent lifecycle operation. Durable task retry and Reconciliation converge as
defined by the [AI Resource Search Spec](ai-resource-search-spec.md). Deleting
the derived document is the correct index result when the Agent is absent,
disabled, or has no online Version.

## 5. Call Interfaces And Declared Endpoints

### 5.1 AgentCallInterface

Each Agent Version contains an ordered, non-empty `callInterfaces[]` list.
Each item contains:

| Field | Required | Meaning |
| --- | :---: | --- |
| `protocol` | Yes | Canonical protocol token, unique within the Version. |
| `protocolVersion` | No | Fast protocol negotiation value; not interface identity. |
| `descriptorMediaType` | Yes | Media type of `nativeDescriptor`. |
| `nativeDescriptor` | Yes | Complete protocol-native descriptor. |
| `endpointSourceOrder[]` | Yes | Both `RUNTIME` and `DECLARED`, exactly once, in preferred order. |
| `endpointSets[]` | No | At most one DECLARED Set containing the static endpoint projection. |

The canonical protocol token matches
`[A-Za-z0-9][A-Za-z0-9-]{0,31}` and is compared case-sensitively. The same
token is used by CallInterface uniqueness, endpoint publication, RAD filters,
and Naming service composition.

The order of `callInterfaces[]` is the default protocol preference. Reordering
the list changes `contentDigest`. The first interface with a usable endpoint is
the SDK's default selection candidate.

`endpointSourceOrder` contains no duplicate and has one of the following
meanings:

- `[RUNTIME, DECLARED]` prefers live addresses and keeps declared addresses as
  fallback;
- `[DECLARED, RUNTIME]` prefers declared addresses.

Single-source, empty, null, duplicate, and unknown orders are invalid.

Source order belongs to one CallInterface, not to the whole Version. It does
not restrict source availability or runtime publication. A discovery filter can select either
source regardless of preference; no filter returns both Sets, including empty Sets. Filter array
order never overrides definition order. Management always permits Runtime queries.

### 5.2 Endpoint Value Object

| Field | Required | Meaning |
| --- | :---: | --- |
| `uri` | Yes | Complete callable URI. |
| `transport` | Yes | Canonical transport token. |
| `priority` | No | Lower values have higher priority. |
| `weight` | No | Load weight among endpoints with equal priority. |
| `metadata` | No | Flat zone, environment, data-center, and extension labels. |

The URI has a non-empty scheme and host. Its port is explicit or can be derived
as a valid `1..65535` default for the scheme. DNS hosts use a case-insensitive
canonical form; IP literals use stable IPv4 or IPv6 representation.

An adapter derives and validates `endpointSets[source=DECLARED].endpoints` from
`nativeDescriptor`. Clients must not edit the two representations
independently. When the same natural endpoint occurs more than once, the first
descriptor occurrence determines list position while the native descriptor
remains byte-for-byte represented by the canonical content.

### 5.3 AG-UI HTTP/SSE Console Binding

The Next Console provides an AG-UI preset for agents invoked through the
standard `HttpAgent` HTTP Server-Sent Events (SSE) transport. The preset creates
one `AgentCallInterface` with this mapping:

| Agent field | AG-UI HTTP/SSE mapping |
| --- | --- |
| `protocol` | Canonical token `ag-ui`, also used by RAD `protocolsAny` and `protocols` filters. |
| `protocolVersion` | Omitted; the preset does not infer an AG-UI version. |
| `descriptorMediaType` | `application/json`. |
| `nativeDescriptor` | `{ "url": "<complete run URL>" }`. |
| `endpointSets[source=DECLARED].endpoints[0].uri` | The same complete run URL, including its deployment-specific path. |
| `endpointSets[source=DECLARED].endpoints[0].transport` | Canonical token `HTTP+SSE`, also used by RAD `transports` filters. |

The run URL MUST be an absolute `http` or `https` URI. Relative URLs, user-info,
fragments, and non-HTTP schemes are invalid. The Console validates the existing
Endpoint URI constraints and preserves the entered path when constructing both
the descriptor and declared Endpoint. They are two projections of one input and
MUST NOT be edited independently.

This preset covers only AG-UI over HTTP POST with an SSE response. It does not
claim support for AG-UI binary, Webhook, or WebSocket transports. An
`HttpAgent` posts a `RunAgentInput` JSON body to this URL with
`Accept: text/event-stream` and reads the resulting AG-UI event stream. Request
headers, including credentials, are client configuration and MUST NOT be added
to the descriptor or Endpoint metadata by this preset. See the
[AG-UI architecture](https://docs.ag-ui.com/concepts/architecture) and
[`HttpAgent` contract](https://docs.ag-ui.com/sdk/js/client/http-agent).

### 5.4 OpenAI-compatible Chat Completions Console Binding

The Next Console preset maps a single Chat Completions deployment to one
`AgentCallInterface`. It uses `protocol=openai-chat-completions`,
`descriptorMediaType=application/json` and omits `protocolVersion`.

| Input | Mapping |
| --- | --- |
| Chat Completions URL | Required. Set both `nativeDescriptor.url` and the single DECLARED endpoint's `uri` to the full HTTP(S) URL. |
| Model ID / Alias | Trim the model name and store it in `nativeDescriptor.model`. When blank, omit the field and let the caller supply a model if needed. |
| Streaming support | `nativeDescriptor.streaming` is `true` for supported and `false` for explicitly unsupported. Omit the field when support is unknown. |

Both JSON responses and SSE streams use the same POST URL and `transport=HTTP`.
The caller selects streaming with `stream: true`. The source order defaults to
`[DECLARED, RUNTIME]` and can be reversed.

Apply the endpoint URI rules in §5.2. Preserve gateway paths and non-sensitive
query parameters without requiring or appending a path suffix. Keep credentials
out of the URL, descriptor and endpoint metadata. The caller supplies them at
invocation time. The Console does not probe the deployment.

Reopen an interface in this preset only when it can be represented losslessly,
allowing canonical endpoint URIs and materialized defaults. Keep extended
descriptors, other transports, multiple endpoints and custom endpoint options
in Custom. Editing only the draft description must preserve the descriptor,
source order and declared endpoint settings, including priority, weight and
metadata. See the [RAD example](./rad-protocol-spec.md#136-openai-compatible-chat-completions).

### 5.5 Agent Client Protocol (ACP) Registry Console Binding

The Next Console provides an Agent Client Protocol (ACP) preset for importing
one agent entry from an ACP Registry index. `agent-client-protocol` is the
protocol token used in stored models and RAD filters; the Console displays it
as `ACP`. This binding does not cover Agent Communication Protocol (#14804),
which was merged into A2A.

The preset creates one `AgentCallInterface` with this mapping:

| Agent field | ACP Registry mapping |
| --- | --- |
| `protocol` | Canonical token `agent-client-protocol`, also used by RAD `protocolsAny` and `protocols` filters. |
| `protocolVersion` | Optional ACP wire-protocol version. It is independent of the registry entry `version` (the agent release) and is omitted when left empty. |
| `descriptorMediaType` | `application/json`. |
| `nativeDescriptor` | `{ "registry": <registry entry>, ... }`. The entry is preserved with its `id`, `name`, `version`, `distribution`, and unknown fields; `remote` is added only when configured. |
| `endpointSets[source=DECLARED].endpoints` | Omitted for stdio-only entries. When remote invocation is configured, contains exactly one Endpoint derived from `nativeDescriptor.remote`. |
| `endpointSourceOrder` | Declared-first or runtime-first user selection. |

Importing a single entry prefills `agentName` from the registry `id` and allows
an independent override. While the user has not edited the Agent name, the
prefill follows the registry `id`; once edited manually, the value is kept when
the entry JSON changes. Preview and submission enforce the Nacos identity
constraint: 1 to 64 printable ASCII characters (0x20 to 0x7E), not only spaces.
The registry `name` becomes `displayName`, `version` becomes the Agent Version,
and `description` becomes the Agent description. Preview and submission validate
the registry `name` against the server's 128 Unicode code point `displayName`
limit; the registry entry remains unchanged, including its `id` and `name`.
Optional `protocolVersion` follows the server's 1 to 64 non-whitespace printable
ASCII character (0x21 to 0x7E) constraint and is omitted when empty.
If the agent version is changed later, the entry version is not rewritten: the
Console shows a warning and stores both values independently. The entire registry
index, arrays, non-object JSON, entries missing `id`, `name`, `version`, or
`distribution`, invalid semantic versions, and entries without a supported
distribution (`binary`, `npx`, or `uvx`) produce actionable validation errors.
Every binary target must provide a non-empty string `archive` containing an
absolute URI and a non-empty string `cmd`; validation identifies the platform
and field, even when another distribution is usable.

ACP registry distribution metadata is not callable Endpoint information. Archive
URLs, package names, executable paths, arguments, and environment variables
remain inside `nativeDescriptor.registry`; they MUST NOT become declared
Endpoints. A stdio-only entry therefore has no declared Endpoint and clients
start the distribution locally from the registry descriptor.

Remote invocation is an optional extension for deployments that explicitly
expose an ACP remote transport. The publisher fills both `remote.uri` and
`remote.transport` or leaves both empty; there is no default transport. When
provided, the Console validates the existing Endpoint URI and transport rules
and derives `endpointSets[source=DECLARED].endpoints` from that pair. The two
representations MUST NOT be edited independently. Only the explicitly provided
remote URI becomes a declared Endpoint; archive and package URLs never do.

Existing custom `agent-client-protocol` configurations use the ACP preset only
when they can round-trip losslessly: exact protocol token, JSON descriptor media
type, only `registry` and optional `remote` fields, valid registry entry, valid
endpoint source order, and either no `endpointSets` (stdio-only) or exactly one
declared Endpoint matching the remote configuration. All other configurations
remain editable in Custom mode and retain their original descriptor and
Endpoint representations on a description-only save. Unedited Custom interfaces
reuse the complete original definition, including Endpoint priority, weight,
metadata, health, bindings, and source-set information.

Credentials, tokens, or other secrets MUST NOT be stored in the registry entry,
`remote`, or Endpoint metadata. See the
[ACP Registry format](https://github.com/agentclientprotocol/registry/blob/main/FORMAT.md)
and [ACP transports](https://agentclientprotocol.com/protocol/transports).


## 6. Management Read Models

Management APIs use bounded views rather than one unbounded aggregate:

| View | Contains | Excludes |
| --- | --- | --- |
| `AgentSummary` | Presentation, governance, and version-catalog summary. | Descriptor, Endpoint, full history, extensions. |
| `AgentOverview` | Full Agent and a bounded page of Version summaries. | Version payload and Runtime Endpoint. |
| `AgentVersionSummary` | Version, status, review Pipeline outcome, author, change description, digest, and timestamps. | CallInterface payload. |
| `AgentVersionDetail` | Exact Version metadata and complete CallInterfaces. | Runtime Endpoint. |
| `RuntimeEndpointSnapshot` | Raw runtime snapshot for one Agent and protocol, optionally filtered by Version. | Descriptor, publisher identity, final discoverability decision. |

`RuntimeEndpointSnapshot` is not paged. It contains:

```text
namespaceId / agentName / version?
callInterface {
  protocol,
  endpointSets[] {
    source = RUNTIME, lastUpdatedTime,
    endpoints[] { uri, transport, priority, weight, metadata,
      bindings[] { runtimeVersion, versionRange }, enabled, healthy }
  }
}
```

Console derives display status from the two booleans; no state property is returned. Evaluation is ordered: `enabled=false` is `DISABLED`; otherwise
`healthy=false` is `UNHEALTHY`; all other items are `AVAILABLE`.
`lastUpdatedTime` is the `lastRefTime` of the Naming `ServiceInfo` projection
from which the snapshot was built. All items from one snapshot therefore share
the same projection observation time. It is not a per-Endpoint distributed
fact or a cache validator and may change whenever Naming rebuilds that Service
projection. Cross-node equality and watch deduplication use the content-derived
`sourceRevision` instead.

`protocol` is required. Without `version`, the snapshot contains one effective
item per natural Endpoint key for that protocol and all of its Version
bindings. With `version`, it retains only bindings matching the supplied
Version and omits an item when no binding remains. Missing instances produce
an empty `callInterface.endpointSets[0].endpoints[]`.
The snapshot does not apply `endpointSourceOrder` and does not claim that an
item is discoverable. A console combines Version detail and snapshots only as
separate read facts.

RAD catalog, discovery, and watch objects are data-plane views and are defined
only by the [RAD Protocol Spec](rad-protocol-spec.md). In particular,
`AgentDiscoveryResult` combines one online Version definition with permitted
DECLARED and RUNTIME Endpoint sets; it is never stored as a fact.

### 6.1 Shared Models and Query Boundaries

Management and discovery use the same concrete Java hierarchy:
`AgentCallInterface → EndpointSet → Endpoint`. Source belongs to EndpointSet.
Definitions contain only DECLARED Sets and retain the complete endpointSourceOrder,
including RUNTIME preferences. Runtime queries return exactly one RUNTIME Set under
callInterface, even when empty; they require no Agent definition and omit descriptors.
The outer RuntimeEndpointSnapshot retains identity and optional version selection;
Console additionally retains namingServiceRef. No nested SnapshotItem remains.

Management includes enabled and puts the Naming observation time once on EndpointSet.
Management sourceRevision is omitted in this iteration. Discover/Watch require sourceRevision
and omit endpointSourceOrder and observations (or serialize them as null). Endpoints include enabled=true; the redundant state property is absent. Their filtering, binding unions,
source order, empty Sets and equality rules remain unchanged. Shared types do not merge queries
or make management and discovery use the same contribution-filtering algorithm.

### 6.2 Write Policy and Definition Storage

Runtime registration and complete replacement accept healthy and enabled, both defaulting to true; explicit null is rejected. This reports
current contribution health; it does not override subsequent Naming liveness permanently.
Active HTTP heartbeats preserve explicitly reported health. Existing recovery liveness rules
continue to apply. DECLARED accepts but does not persist health or management state, and returns default healthy/enabled=true. Deregistration reads only natural-key
business fields and ignores other shared Endpoint properties. Each Endpoint input binding inherits Batch defaults field by field. EndpointSet revision and observation values are maintained by the server. Definition input sourceRevision
is ignored. Malformed JSON types and invalid identity, URI, metadata or batch versions remain errors.
Java setters alone do not send any write.

AgentVersionContent remains an internal envelope with shared concrete members. Storage explicitly
projects complete definitions and declared addresses, excluding runtime fields, health, revisions
and observations. Read validation follows the same new shape. BETA storage/export compatibility
is out of scope. The digest covers the exact saved bytes; derived references agree with that digest.
Artifact exports the same definition structure after projection; native A2A AgentCard stays unchanged.
Write normalization removes managed fields; read copies preserve the fields allowed by their view.

### 6.3 Acceptance

The [endpoint test plan](../../../Codex/design/nacos-3.3-client-ai-api/MODEL_ENDPOINT_TEST_PLAN.md)
tracks 16 groups spanning contracts, storage, runtime, Watch, legacy A2A, migration, index, artifacts,
Console and transport bindings. Passing execution evidence is recorded separately from planned cases.
Historical A2A migration remains in scope; real fault recovery and cluster fault injection stay deferred.
The default-discovery protocol union issue MODEL-D01 is recorded separately and is not changed here.

## 7. Capacity And Security

The target management model enforces these limits before writing an Agent or
Version fact:

| Field | Limit |
| --- | ---: |
| `displayName`, `provider.name` | 128 Unicode code points. |
| `description` | 2048 characters. |
| Icon, provider, or declared Endpoint URI | 2048 characters. |
| Public tags | 32 items, 64 characters each. |
| Agent `extensions` | 32 items; key 128 characters; serialized UTF-8 JSON total 16 KiB. |
| `protocol`, `protocolVersion` | 32 and 64 characters. |
| CallInterfaces per Version | 16. |
| Declared Endpoints per CallInterface | 64. |
| Endpoint metadata | 32 items; key 64 and value 256 characters. |
| `AgentVersionContent` | 1 MiB. |

`biz_tags` stores only public tags supplied by the user and does not contain
server-derived indexes. Its serialized JSON must not exceed 1024 characters.

Descriptors, extensions, and Endpoint metadata must not contain plaintext
credentials. Audit records must not log complete native descriptors, security
schemes, or sensitive Endpoint metadata. Runtime publication and physical
storage limits are defined by the
[Agent Storage Spec](agent-storage-spec.md).

## 8. A2A Compatibility Boundary

After migration, old A2A APIs are compatibility facades over the Agent model;
they do not create a second AgentCard fact source.

| A2A value | Agent model projection |
| --- | --- |
| AgentCard name and version | `agentName` and Agent Version identity. |
| Complete AgentCard | A2A CallInterface `nativeDescriptor`. |
| A2A protocol version | CallInterface `protocolVersion` and native descriptor. |
| Root URL and supported/additional interfaces | Adapter-derived declared Endpoints. |
| `registrationType=URL` | Declared-first source order. |
| `registrationType=SERVICE` | Runtime-first source order. |
| Runtime A2A endpoint version | `runtimeVersion` and exact `[version]` range. |

The A2A compatibility facade supports only the A2A protocol, so old A2A latest
and common Agent latest use the same label. The adapter reconstructs old query
DTOs from the native descriptor and the applicable Endpoint projection. It
uses declared addresses for URL-style reads and runtime addresses for
service-style reads, with declared addresses as the compatibility fallback
when no runtime address exists.

New writes through old APIs apply the identity, Version, immutability, and
capacity rules in this spec. They may use an audited internal direct-online
transition to preserve code-first A2A publication, but they must not overwrite
different content in an already published Version.

Runtime A2A publication and deregistration projection are defined by the
[Agent Storage Spec](agent-storage-spec.md).

Historical Config rows, historical Naming layouts, mixed-member operation,
source cutover, rollback, and malformed historical identities follow the
[Historical A2A Upgrade Migration Spec](a2a-upgrade-migration-spec.md). During
`AUTO` synchronization, a completely reconciled Agent may be visible through
canonical reads, but `legacy-a2a-migration-v1` facts remain read-only to normal
Agent mutation paths until terminal cutover. A conflicting independently
created canonical Agent is never overwritten. These migration restrictions do
not relax this target model's identity, lifecycle, validation, storage, Search,
or visibility rules.

The temporary migration implementation is targeted for removal in Nacos 4.0.
Already canonical Agent facts and the pure AgentCard adapter remain valid after
that removal.

Agent and AgentSpec resources may reference each other through a general
resource relation, but neither owns the other's lifecycle. This version does
not add Agent-specific `sourceRef`, `defaultInterfaceId`, `interfaceId`,
`descriptorDigest`, or random Endpoint identifiers.

Java binding: the shared Agent/RAD package, abstract field bases and concrete model boundaries
follow [Agent API Spec — Java model binding](./agent-api-spec.md#java-model-binding).
This organization does not rename protocol/schema concepts or change storage and discovery semantics.

### Serializer-independent public models (Schema 0.5.0)

Optional reference properties may be absent or null, without adding new business meaning. Endpoint priority/weight/healthy/enabled are non-null effective values: 0/1/true/true, respectively. Priority sorts ascending. Definition storage remains an explicit projection and excludes health, bindings, enabled and observations. Management runtime queries retain current Naming health and enabled. Java derived version helpers are onlineCnt()/latestVersion(); JSON remains labels plus onlineVersions.

Use [management schema 0.5.0](../../schemas/ai/agent/agent-management.schema.json). [Artifact schema 0.5.0](../../schemas/ai/agent/agent-artifact.schema.json) references that public shape; the artifact payload schemaVersion remains 1.0. Historical schema revisions are retained in Git tags/commits.

The shared JSON Schema retains the default PUBLIC/PRIVATE contract. AgentModelValidator resolves supported scopes internally through AgentScopeProvider without changing caller signatures; without a provider, only the built-ins are accepted. Deployments that declare additional scopes must extend their schema distribution accordingly; the upstream schema is not relaxed to accept arbitrary strings.
