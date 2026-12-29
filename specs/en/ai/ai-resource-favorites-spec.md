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

# AI resource favorites (proposal)

**Status** — Under review for [#15313](https://github.com/alibaba/nacos/issues/15313). No endpoint or table is available yet.

A user who works on two devices should be able to find the same bookmarked Skill or MCP server on both. A favorite belongs to one identity. It does not change shared tags, grant read access, subscribe the user to updates, or pin a version.

## Scope for review

Use the [AI resource identity](ai-resource-model-spec.md) of namespace, type and name. Start with `skill` and `mcp`. For example, a Skill and an MCP server both named `weather` can be saved and removed independently. Other types require an explicit decision about their client read and lifecycle rules.

The proposed Client HTTP surface is `/v3/client/ai/resources/favorites`. It follows the shared resources route and leaves existing search and type-specific APIs unchanged.

| Method | Input | Proposed result |
| --- | --- | --- |
| PUT | Namespace, type and name | Ensure one favorite for an eligible resource. Repeating the operation preserves its position. |
| DELETE | Namespace, type and name | Remove only the caller's relation. Return success even when absent or the resource is no longer readable. |
| GET | Namespace, optional type, pageNo and pageSize | Return a page of current summaries and the visible total, newest favorites first. |

Use `namespaceId` with the existing default namespace normalization, `resourceType` and `resourceName`. The proposed summary carries these three fields and the current client-visible description. Use existing V3 response envelopes, parameter validation and page limits. Reject unsupported types. No user identifier comes from request parameters.

## Read and write rules

- Require a stable authenticated identity from the request context for all operations. Without one, reject the request, even for a public resource. Never share an anonymous favorites list.
- PUT requires the same access, visibility, enabled status and usable version as the corresponding client read. Apply existing unreadable-as-absent behavior. DELETE only needs access to the caller's own relation and must not reveal resource existence.
- GET intersects the caller's favorites with the current eligible resources. Apply [visibility advice](../auth/visibility-plugin-spec.md), explicit grants and per-resource checks before counting and paging. Use one ordering across types. Do not concatenate pages from separate searches.
- Use a deterministic descending order by creation time and a unique relation ID. Repeating PUT leaves both unchanged. Revocation, disabling or taking the last usable version offline hides the entry. Restoring eligibility makes it visible again.
- For example, if a user saves A, B and C in that order and loses access to B, page one of size two must contain C and A with total two.

## Persistence and lifecycle

Store the relation separately from resource metadata and version content. The logical uniqueness constraint covers caller identity, normalized namespace, type and name. Bind the relation to the current metadata row ID internally to distinguish delete and recreate. Never expose that internal ID. Resolve descriptions on read.

Reuse the existing external and embedded persistence paths. Enforce uniqueness in storage across instances. Serialize creation against final metadata removal using a short transaction or conditional write on the same row ID. An insert for a retired row must not attach to a replacement. A repeated PUT may succeed as a duplicate only for the same resource instance.

At the [final metadata deletion](ai-resource-lifecycle-spec.md) boundary, remove all relations for that resource instance together with its metadata. Failed cleanup leaves the existing retry path intact. Version changes alone retain favorites. A stale cleanup retry must never delete a new instance's relations.

## Implementation acceptance criteria

- Exercise two users, two namespaces and two types sharing a name. Verify identity isolation, missing identity, duplicate writes, repeated removal and current descriptions.
- Verify visibility changes, explicit grant revocation, page boundaries and ties in creation time. Check both rows and totals.
- Test concurrent saves from separate service instances, deletion racing a save, cleanup rollback, and same-name recreation against MySQL and embedded Derby.
- In the implementation PR, update the V3 API surface, Client API scenario matrix, OpenAPI integration cases and coverage registry together. Include visibility account tests. Keep SDK, Console, subscriptions and new resource types out of this first change.

## Decisions requested

1. Should the first implementation expose the common Client route above or use a Console route for personal preferences?
2. Should both types ship together, or should the common relation first serve Skills alone?
