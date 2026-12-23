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

# Nacos Client Local Cache And Redo Spec

This document defines client-side local cache, local failover, listener
recovery, subscription recovery, and redo behavior. It expands the recovery part
of the [Client Runtime Spec](client-runtime-spec.md).

## 1. Local Data Classes

Client runtime uses several local data classes:

| Data class | Source | Purpose | Authority |
|------------|--------|---------|-----------|
| Config failover file | User-maintained local file | Emergency override for a known Config item. | Highest local read priority, but never writes back to server automatically. |
| Config snapshot | Server query response | Last known Config content and encrypted data key for read fallback. | Recovery cache only. |
| Config listener state | SDK listener registration | Tracks known group keys, listener MD5, and fuzzy watch state. | Runtime intent only. |
| Naming service-info cache | Server push or query response | Last known instances for subscribed or queried services. | Recovery cache only. |
| Naming failover data | User or extension provided local failover source | Overrides discovery view while failover switch is enabled. | Local discovery override only. |
| Redo data | SDK register, subscribe, or endpoint operation | Restores runtime intent after reconnect. | Runtime intent only. |
| RAD discovery and Watch state (target) | Discover result or Watch registration | Last complete Agent discovery snapshot and Watch intent. | Recovery cache and runtime intent only. |

Local data must not be treated as server-side committed state unless a domain
spec explicitly says so.

## 2. Config Local Recovery

Config read priority is:

1. User-maintained local failover file.
2. Server query.
3. Local snapshot.

The failover file is not created automatically by the client. It exists for
emergency scenarios where an application must boot or continue with a local
override while the Nacos server is unavailable or a remote change is unsafe.

Snapshots are written after successful server queries and removed when the
server confirms that a Config item does not exist. Encrypted data key snapshots
are stored separately from content snapshots. Config filters, including
encryption filters, are applied after the selected local or remote content is
loaded.

Snapshot use is controlled by the `configSnapshotEnabled` client property, which
defaults to `true`. The client reads this property once per JVM, when the
snapshot switch class is initialized, so a later change in the same JVM has no
effect. When snapshots are disabled, the client attempts the existing local
configuration cleanup during that same initialization. A recoverable cleanup
failure, such as a runtime or linkage error, is logged and leaves snapshots
disabled instead of failing the switch initialization; fatal VM errors are not
masked.

Config listeners must check local failover files before sending listener checks.
When a failover file appears, changes, or disappears, the listener state must be
updated and listener callbacks may be triggered according to `CacheData` MD5
rules.
The listener sync cycle that detects removal of a failover file must include
that entry in the server check.

## 3. Config Listener And Fuzzy Watch Recovery

Config gRPC clients register handlers for Config change notification, client
metrics requests, and fuzzy watch notification. On connect, the client must
notify the listen context and fuzzy watch context so known subscriptions are
resynced. On disconnect, it must mark affected `CacheData` entries and fuzzy
watch contexts inconsistent with the server.

Config listener recovery is not a redo of writes. It is a resync of read/watch
runtime intent.

## 4. Naming Local Cache

Naming service-info cache stores `ServiceInfo` objects keyed by grouped service
name and clusters. Server push or query responses update the in-memory map and
schedule a disk-cache refresh when the instance view changes.

For an accepted update, replacing the cached value and obtaining the previous
value must be atomic. Instance differences must use the value actually replaced
by that update, including when push and query responses are processed concurrently.

The cache is a recovery aid:

- it may be loaded at startup when the load-cache option is enabled;
- it may serve a temporary discovery view during network disruption;
- disk cache refresh may be asynchronous and eventually consistent with the
  in-memory view;
- it must not create, update, or delete Naming server-side resources.

Push-empty protection may ignore empty or invalid pushes to avoid replacing a
known usable view with an accidental empty view.

### 4.1 Cached Reads With Active Naming Subscription Intent

Java SDK discovery queries with `subscribe=true` must use an existing cached
view, including an empty view, for subsequent query processing without synchronous
resubscription when an active local subscription intent exists. Active intent
means the client still expects the subscription to be maintained and cancellation
has not begun. Subscription intent is retained across disconnects. Background Redo
is responsible for retrying subscription recovery without requiring application
queries; cached reads must preserve that recovery.

Active intent does not require a previously successful subscription. If the
first subscription attempt fails while cache exists, later queries use the cached
view for subsequent query processing while background Redo retries. Loading disk
cache alone does not establish subscription intent.

With cache but without active intent, including after cancellation, queries attempt
synchronous subscription and fall back to cache on `NacosException`. Without cache,
queries retain synchronous subscription and existing exception behavior. Instance
filtering and selection rules remain unchanged. Explicit listener subscription
and `subscribe=false` queries retain their existing semantics.

## 5. Naming Failover View

Naming failover is a local discovery override. When the failover switch is
enabled and valid failover data exists for a service, the SDK may return the
failover view instead of the normal server-driven view.

Changing the failover switch or failover data should publish instance-change
events when the visible instance set changes. When failover is disabled, the SDK
returns to the normal cached server view and should notify listeners if the
visible view changes.

Naming failover must not be used as a server-side data repair mechanism.

## 6. Redo Model

Redo restores runtime intent after a connection is lost and re-established.
Redo data records:

- the expected final state, such as registered or unregistered;
- whether the data was successfully registered on the previous connection;
- whether an unregister operation is in progress;
- the domain payload needed to repeat the operation.

Redo operations include:

- register again;
- unregister again;
- remove obsolete redo data;
- do nothing when the current runtime intent is already satisfied.

Redo tasks must run only when the runtime connection is connected. On
disconnect, registered redo data must be marked not registered so the next
connected period can repair the server-side attachment.

## 7. Domain Redo Rules

Naming redo covers:

- ephemeral instance registration;
- batch ephemeral instance registration;
- service subscription;
- fuzzy watch consistency state.

For single and batch ephemeral registration, the SDK sends and caches a snapshot
of the instances and their metadata. Changes to caller-owned instances, metadata,
or the batch list after registration do not change what the SDK replays.

Persistent Naming service state is server-owned and should not be restored by
client redo unless the domain explicitly treats the operation as runtime intent.

AI redo covers runtime endpoint and subscription intent, such as MCP or Agent
Endpoint registration. AI resource publish/delete semantics remain governed by
the [AI Registry Spec](../ai/ai-registry-spec.md). The target Agent/RAD rules
are specified in Section 8.

Config listeners are recovered through listener resync and fuzzy watch resync.
Config publish/delete operations are not automatically redone by the Client SDK.

## 8. Agent And RAD Target Recovery Contract

This section defines the recovery contract for the new Agent/RAD SDK. The gRPC
path becomes active after the Agent/RAD abilities from the
[Agent API Spec](../ai/agent-api-spec.md) are negotiated. The HTTP path uses
the same local desired state without depending on a gRPC ability.

### 8.1 Endpoint Publication Redo Identity

The SDK keeps desired Endpoint publication state per publication identity and
stores the complete Batch payload needed for replay. The redo key is:

```text
(namespaceId, agentName, protocol)
```

Each key stores exactly one complete `AgentEndpointRegistrationBatch`.
Register copies and validates every Endpoint before atomically replacing the
old record with the submitted complete Batch; it does not merge Endpoint
upserts. `runtimeVersion`, `versionRange`, and every Endpoint payload field are
record content and may all be replaced by the next Register.

Deregister removes members from that desired Batch by Endpoint natural key.
When Endpoints remain, the SDK sends the complete remaining Batch through
Register. When none remain, it sends whole-publication deregistration and
removes the desired record after completion. The redo payload retains complete
URI, priority, weight, and metadata values.

### 8.2 HTTP And gRPC Publisher Recovery

An HTTP Agent publisher generates one `X-Nacos-Client-Id` for an SDK instance.
That id remains stable across request retries, server selection changes,
failover, heartbeat, and redo for the lifetime of the SDK instance. A process
restart creates a new id.

When any Agent Endpoint request returns `HTTP_CLIENT_NOT_FOUND`, the SDK marks
all Endpoint redo records owned by that HTTP client as unregistered and redoes
every complete desired publication group. Retrying only the failed Endpoint is
insufficient because the server has declared the complete HTTP client state
absent.

gRPC Endpoint intent is owned by the current connection id. After reconnect,
the SDK obtains a new connection id, marks all Endpoint redo records from the
old connection unregistered, and replays complete desired groups under the new
connection. HTTP and gRPC publisher records stay separate; one transport must
not deregister contributions owned by the other.

The AI gRPC connection also carries an opaque UUID that remains stable only for
the lifetime of that SDK process. It lets the server reattach temporary
historical-A2A physical child publishers when a new connection id replays one
logical Publication after reconnect. It does not change the public redo key,
the current-connection ownership of SDK intent, or sticky transport ownership;
a process restart creates a new UUID.

In Agent `AUTO` transport mode, a Publication selects and caches its
`ownerTransport` before the first send. Subsequent complete-Batch replacement,
partial deregistration, whole-publication deregistration, HTTP heartbeat, and
redo for the same `(namespaceId, agentName, protocol)` use that owner. A client
may concurrently hold different Publications owned by HTTP and gRPC, but a
connection-state change never migrates an existing Publication owner, and HTTP
maintenance never processes a gRPC-owned record.

The SDK uses a soft watermark of 100 Runtime Endpoint entries across retained
complete publication batches by default, configurable with
`nacosAiAgentEndpointMaxPublications`. If the entry count before an atomic
Register is below the watermark, the SDK retains the whole validated batch even
when it crosses the watermark. At or above it, equal-size or shrinking
replacement remains allowed, while a new or growing batch is rejected without
partial cache mutation. The server separately enforces its authoritative
per-Client watermark. A local or remote publication-capacity rejection is a
definitive write failure: the rejected identity is removed from the publication
manager and gRPC redo cache, and HTTP maintenance must not heartbeat or retry
it. Other transient 5xx transport failures retain the existing rollback and
redo behavior.

### 8.3 Local Watch Manager And Wire Intent

The canonical local Watch key contains:

```text
(namespaceId, canonicalAgentReference, canonicalFilter, listenerIdentity)
```

Reference canonicalization preserves exact Version, Label, explicit latest,
and unspecified-version semantics. Filter collections and maps participate in
canonical value equality. Listener identity is the same instance used to
cancel. One record owns the defensive request copy, listener, last complete
result, canonical fingerprint, availability state, selected Wire transport,
Wire generation/key, dirty/refresh state, and bounded retry state. Transport
adapters never own another listener or result cache.

The local Watch manager retains at most 300 distinct canonical subscription
keys by default, configurable with
`nacosAiAgentDiscoveryMaxSubscriptions`. An over-limit subscribe fails before
the initial Discover, cache insertion, or Wire scheduling. Duplicate subscribe
is idempotent, and unsubscribe or shutdown releases capacity. A rejected local
or server capacity registration is rolled back completely and does not enter
retry. Any batch mutation uses the soft pre-operation watermark and either
retains the whole normalized batch from below the watermark or rejects growth
without partial insertion.

Wire Intent is derived from, and never replaces, local intent:

- gRPC state stores the current connection-scoped `watchKey`; disconnect clears
  that key and marks the record for resubscription under the new connection;
- HTTP state contributes the request and fingerprint to the next complete-list
  batch generation; it stores no durable server key;
- polling fallback schedules bounded periodic Discover without changing the
  canonical identity;
- an accepted Hint only marks refresh dirty. One serialized current-fact
  Discover computes the complete fingerprint, atomically updates cache, and
  dispatches a listener event outside transport I/O;
- unsubscribe removes the listener and local intent before best-effort Wire
  cleanup, so late gRPC hints and HTTP responses cannot invoke it.

The [Runtime Push And Reconnect Spec](runtime-push-reconnect-spec.md) defines
the corresponding transport recovery and latest-projection push discipline.

### 8.4 Legacy A2A Compatibility Recovery

The namespace-bound `A2aService` uses `(agentName, exactVersion)` as the local
redo identity for legacy Version-specific Endpoint publications. Different
exact versions never overwrite one another. A redo record stores a defensive
snapshot of the Endpoint collection and fields such as URI, transport, and
metadata. Later caller mutation of an original `AgentEndpoint` or collection
must not change reconnect intent.

During the temporary historical A2A `AUTO` migration, the client still owns
exactly one logical redo record and sends exactly one legacy publication
request. The server may materialize that request into a historical primary and
canonical mirror, or a canonical primary and optional historical shadow, as
defined by the
[Historical A2A Upgrade Migration Spec](../ai/a2a-upgrade-migration-spec.md).
The client does not cache physical child-publisher ids, double its local
capacity, or independently retry one layout. Reconnect replays the complete
logical record once under the new connection, and the server rebuilds the
layouts required by its current migration marker. For the current Java SDK,
the server derives those children from the process-stable connection label and
claims a matching Distro replica before replay, preventing old and new
connection ids from creating duplicate physical contributions. Older clients
without the label keep the connection-scoped compatibility path and rely on
normal Distro expiry after an owner restart.

A successful primary response remains a successful client operation when a
required mirror or optional shadow enters bounded server-side retry. A primary
failure remains a normal controlled SDK failure. Migration completion may
remove a historical child when the frozen shadow policy is disabled without
changing the client's redo identity or desired batch.

Exact-Version and latest legacy AgentCard subscriptions are distinct local
identities. Whether a returned Version is currently latest cannot replace the
caller's subscription identity; one change notifies every affected exact and
latest key. A latest-pointer move still produces a latest change when the
target exact Version is already cached. Resubscribing after cancellation must
restart polling even when the current value is served from cache. SDK shutdown
stops every legacy AgentCard cache-holder poll.

## 9. Shutdown

SDK shutdown must clear in-memory redo state, stop background retry tasks, close
transport clients, and stop local cache/failover refresh tasks. Shutdown should
not delete user-maintained failover files or server-derived snapshots unless the
user explicitly calls a cache cleanup operation.

Agent shutdown additionally cancels the HTTP batch long poll, best-effort
unsubscribes current gRPC wire keys, rejects late generations, stops fallback
polling, and shuts down listener execution after preventing new callbacks.

## 10. Pending Issues

- Naming redo currently uses its own implementation while newer AI redo uses
  common redo abstractions. The implementations should converge on the shared
  redo model.
- Config listener recovery, Naming redo, AI redo, and runtime push recovery
  defined by the [Runtime Push And Reconnect Spec](runtime-push-reconnect-spec.md)
  should share common observability fields.
- Multi-language SDKs should document which local cache and redo behaviors they
  support and where they intentionally differ from Java.

### 8.5 Adapted A2A Runtime Intent

When A2A uses RAD, the publication state additionally retains per-exact-Version
reference snapshots and per-Endpoint continuous ranges. This state is committed,
rolled back, replayed and removed together with the existing complete Batch and
sticky owner transport; it is not a second redo cache. Same-publication native
RAD/A2A source exclusion follows the [A2A Agent Spec](../ai/a2a-agent-spec.md).
The gRPC task delegates managed publications to that same serialized owner.
Expected snapshot identity prevents old work from overwriting a newer write;
completed/rejected replay reconciles only its own current redo record.
