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

# Config Publish And Query Spec

This document defines Config publish, delete, query, list, import, export, and
clone semantics.

## 1. Publish

Publishing a formal Config writes the resource identified by
`namespaceId + group + dataId`.

Publish behavior:

- validates identity, content, tag, metadata, namespace, and capacity limits;
- normalizes blank namespace to the default namespace id;
- normalizes invalid config `type` to `text`;
- encrypts content when the dataId matches an encryption plugin and no
  `encryptedDataKey` is supplied;
- writes the formal config or the gray config variant according to request
  fields;
- records persistence trace data;
- publishes a Config change event after a successful write.

Config change events follow the
[Event Dispatch And NotifyCenter Spec](../design/foundation-event-dispatch-spec.md).

CAS publish must compare the supplied `casMd5` with the stored md5. A mismatch
is a resource conflict and must not overwrite the stored config.

For formal Config updates, omitting `configTags` or `desc` preserves that
field, explicitly passing an empty string clears it, and passing a non-empty
value updates it. This applies independently to each field in ordinary and CAS
publishes. A CAS conflict preserves both the stored content and metadata.

## 2. Delete

Deleting a formal Config removes the resource identified by
`namespaceId + group + dataId`, records a remove trace, and publishes a Config
change event. Deleting a gray config removes only the named gray variant.

Deleting a missing config is tolerated by compatibility surfaces, but new
management workflows should avoid presenting a missing delete as evidence that a
resource previously existed.
Batch delete by storage ID is a management operation. The request must carry or
default a normalized `namespaceId`, and implementations may delete only matching
IDs inside that namespace. Missing IDs and IDs that belong to another namespace
may be skipped, but configs in other namespaces must not be deleted.

The `ids` parameter on current batch-delete APIs is a deprecated compatibility
selector and is pending removal. Future batch-delete APIs should select configs
by `namespaceId`, `groupName`, and `dataId`, or by an explicit list of those
identity tuples, instead of exposing persistence IDs.

## 3. Runtime Query Chain

Runtime query uses the Config query chain. The default chain is:

```text
entry/cache lock
  -> content type wrapper
  -> gray rule match
  -> special tag not-found handling
  -> formal config fallback
```

The effective semantic order is:

1. Normalize namespace and find the cache item for `dataId + group + namespace`.
2. If the cache item is missing, return config-not-found.
3. If the cache item is being dumped or locked for modification, return query
   conflict and let the client retry.
4. Match gray rules against request labels such as client IP and tag.
5. If a gray rule matches, return the matched gray content, md5,
   `encryptedDataKey`, last modified time, config type, and gray metadata.
6. If an explicit special tag was requested but no matching tag gray exists,
   return a tag-specific not-found response.
7. Return formal config content, md5, `encryptedDataKey`, last modified time,
   and config type.
8. Resolve the response content type from the config type, defaulting to text.

Existing formal config content may be empty or whitespace-only. Queries must
return that content unchanged with its metadata. Only a `null` content read
denotes missing formal content; blank-content checks must not determine existence.

Runtime query must use cached and dumped content rather than broad persistence
queries. The shared dump and cache boundary is defined by the
[Persistence And Dump Spec](../design/foundation-persistence-dump-spec.md).

If disk-path safety rejects a Config identity during a synchronous runtime
query, HTTP APIs must return a 400 parameter-validation response and RPC APIs
must expose the corresponding invalid-parameter error code. The rejection must
not be converted to a 500 server error.

## 4. Admin Query

V3 Admin and Console Config detail responses include `schema` as optional text
from the stored Config metadata. The response preserves stored text, including
an explicitly stored empty string. When no value is stored, the model value is
null and the response may omit the field under the default serialization rules.
This field does not change runtime Config content or validation. Gray detail
models inherit the field with a null value because gray storage does not retain
schema metadata; their responses may also omit the field.

Admin query returns Config detail for management users. When the stored config
is encrypted, Admin query decrypts the content before returning the detail
object.

Runtime query responses may include encrypted content and `encryptedDataKey`.
Client-side decryption belongs to the client config filter and encryption
plugin path described by the [Config Encryption Plugin Spec](../plugin/config-encryption-plugin-spec.md).

## 5. List And Search

Config list and search are management operations. They support exact or fuzzy
conditions over `dataId`, `groupName`, `namespaceId`, `appName`, `configTags`,
`type`, and content detail depending on the API.

Search must be protected by queue, thread, capacity, and wait-time controls so a
broad management search does not disrupt runtime query and listen paths.
Executor and queue boundaries are defined by the
[Task Execution Spec](../design/foundation-task-execution-spec.md).

## 6. Import, Export, And Clone

Import, export, and clone are management operations:

- export packages config content plus metadata;
- import requires metadata and content to agree, applies the requested
  same-config policy, and publishes change events for successful writes;
- V3 Admin and Console import return `DATA_EMPTY` for a missing upload and
  `METADATA_ILLEGAL` for missing, empty, or malformed archive metadata. Both
  errors use the standard V3 result envelope;
- clone copies selected configs into a target namespace and optionally target
  group or target dataId;
- clone source config IDs must be resolved only in the normalized source
  namespace, while cloned configs are written to the normalized target namespace;
  omitted source namespace defaults to the target namespace for same-namespace
  compatibility;
- a separately deployed console preserves the Admin clone response's business
  code, message, and data, including failures returned with HTTP 200;
- Next Console displays clone business failures in both deployment modes. For
  clone `DATA_EMPTY`, it shows a localized message that the source configuration
  could not be found and suggests refreshing the list;
- Maintainer SDK `cloneConfigWithResult` exposes the complete clone result.
  Implementations that cannot provide it report `SERVER_NOT_IMPLEMENTED`;
  the existing map-returning clone method retains its semantics.
- import and export must preserve config type, description, app name, group,
  dataId, content, configuration tags, and encryption semantics. Exported V3
  archive entries represent untagged configs with an explicit empty string.
  On overwrite, an omitted or YAML null `configTags` preserves existing tags,
  an empty string clears them, and a non-empty value replaces them.
- Admin and Console import validate every archive entry against the existing
  config tag limits (at most 5 tags, each at most 64 characters) before any
  configuration is written. Invalid tags return `METADATA_ILLEGAL` with
  `succCount = 0`. After validation, duplicate tags are removed before
  persistence, retaining the first occurrence of each exact tag value in its
  original order.
- when export selects configs by storage ID, the exported result must be scoped
  to the normalized request `namespaceId`.
- the `ids` selector on current export APIs is a deprecated compatibility path
  and is pending removal; future export selection should be based on
  `namespaceId`, `groupName`, and `dataId` identity rather than persistence IDs.

## 7. Interface Rules

| Surface | Rule |
| --- | --- |
| HTTP Open API | Query one known config through `/v3/client/cs/config`; no HTTP listen or broad management behavior. |
| HTTP Admin API | CRUD, metadata, list/search, import, export, clone, beta query/delete, listener, capacity, metrics, and ops use `/v3/admin/cs/*`; Admin clone uses `namespaceId` as target namespace and optional `sourceNamespaceId` as source namespace. |
| HTTP Console API | Console clone uses `namespaceId` as source namespace and `targetNamespaceId` as target namespace; omitted `namespaceId` defaults source to target. |
| gRPC API | Query, publish compatibility, remove compatibility, listen, fuzzy watch, and push messages must preserve the same Config identity and md5 semantics. |
| Client SDK | Runtime query and listener APIs should be preferred for applications; broad management APIs belong to Maintainer SDK. |

### Publish operation messages

Ordinary and CAS publish APIs may accept optional `changeMessage` and handle
inserts and updates identically, without checking whether the config is new.
Console create and delete workflows have no message input. Delete, Beta, tag/gray,
and rollback APIs are out of scope in this phase. Messages belong to the
successful publish, not config description or content. Omitting the parameter
preserves existing behavior; failed CAS records no message.
See [Config Persistence And History Spec](config-persistence-history-spec.md#publish-operation-messages)
for input rules (512 Unicode code points), JSON storage, history-detail
display, plugin degradation, and acceptance scenarios. This is a target for
review, not a claim that current APIs implement and validate this scope.
