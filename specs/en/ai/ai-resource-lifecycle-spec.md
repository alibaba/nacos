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

# AI Resource Lifecycle Spec

This document defines common lifecycle rules for versioned AI Registry
resources. Type-specific specs may refine these rules.

## 1. Status Model

Metadata status:

| Status | Meaning |
| --- | --- |
| `enable` | Resource is available when visible and at least one queryable version exists. |
| `disable` | Resource is disabled at metadata level; type specs define query behavior. |

Version status:

| Status | Meaning |
| --- | --- |
| `draft` | Editable version under construction. |
| `reviewing` | Submitted for publish pipeline review. |
| `reviewed` | Pipeline review completed and waiting for explicit publish, force publish, redraft, or resubmit. |
| `online` | Published and queryable. |
| `offline` | Existing version removed from normal runtime routing. |

## 2. Standard Flow

The standard lifecycle is:

```text
create/upload draft
  -> update draft
  -> submit
  -> reviewing
  -> reviewed
  -> publish
  -> online
  -> offline/online toggle or delete
```

If no publish pipeline is enabled or no pipeline node matches the resource
type, `submit` may publish directly according to the type implementation.

`force-publish` bypasses pipeline validation and must remain an administrative
operation. It accepts only `draft`, `reviewing`, and `reviewed` versions;
`online` and `offline` versions must be rejected.

## 3. Draft Rules

- A resource should have at most one working draft unless a type spec defines
  overwrite or multi-draft behavior.
- Draft creation may create a new metadata row or fork from an online version.
- Draft update must only modify the current draft version.
- Deleting a draft clears the metadata `editingVersion` pointer and deletes the
  draft version row and storage content.
- Upload operations may be type-specific but should still produce a draft
  version unless the operation is explicitly bootstrap/import.

### Numbered Skill and AgentSpec drafts

Creation, import and fork strictly insert the new version. A duplicate is a
conflict and must never overwrite an existing row. Commit a new resource and
its first version together. For existing resources, compare the observed
resource id and metadata revision and commit the version change and working
pointer in the same transaction. An overwrite must still target the observed
draft row and storage revision. On an explicit delete, retain the pointer and
descriptor with status `deleting` until storage cleanup succeeds. Reject edits
and submission during cleanup and allow the delete to be retried.

Legacy per-file providers reuse physical paths. Check for conflicts before
writing shared files. JDBC reserves the resource row and embedded storage
serializes writers on the same node before submitting the metadata batch.
Rolling back metadata cannot revert individual files already written.

Read every referenced file before submitting. Bind the resource and row ids
and storage revision to the execution in `publishPipelineInfo.contentRevision`.
Commit reviewing status, pointers and execution together before dispatch.
Ignore callbacks for another identity, revision or execution. Publish checks
the bound revision when present. Legacy reviews without a revision retain
their existing approval checks.

## 4. Review And Publish Rules

- Submit resolves an explicit version, the current `editingVersion`, or a
  `reviewingVersion` in `reviewing` or `reviewed` status.
- Submit must fail when no draft, reviewing, or reviewed target exists.
- Submit accepts a target version in `draft`, `reviewing`, or `reviewed` status.
  `draft` and `reviewed` targets enter the review/direct-publish flow. A
  `reviewed` target is treated as a resubmission and must not bypass the
  pipeline into the publish flow. A `reviewing` target is an idempotent no-op
  that returns the current version without starting another pipeline.
- A current terminal pipeline result (`APPROVED` or `REJECTED`) left on a
  `reviewing` version is treated as an interrupted completion transition and
  normalized to `reviewed` before resubmission. A result marked
  `historical=true` belongs to a previous review cycle and must not complete
  the current review; submit remains idempotent.
- Calling submit on a version in `online` or `offline` status must return
  `INVALID_PARAM` and must not mutate version status or metadata pointers.
- A reviewing version must be recorded in metadata as `reviewingVersion`.
- Pipeline execution state may be written to `publishPipelineInfo` and
  `pipeline_execution`.
- Approved and rejected pipeline results move the version to `reviewed`; users
  must explicitly redraft the version when further editing is required after a
  rejected result.
- Publish moves the version to `online`, clears working pointers, increments
  `onlineCnt` when needed, and the server manages the `latest` label according
  to the resource type spec.
- When a resource type maintains a separate compatibility serving projection,
  the lifecycle row is the durable desired state. Projection convergence follows
  the lifecycle mutation, and the operation reports success only after the
  projection is verified. A convergence failure preserves the lifecycle row so
  an idempotent retry or reconciler can finish the projection.
- Publish and force-publish requests may keep the historical
  `updateLatestLabel` parameter for compatibility. This parameter is deprecated;
  new clients must not send it. When it is absent or `true`, the published
  version becomes the server-managed latest version.
  Label update APIs must ignore any client-provided `latest` label key and
  merge the current server-managed `latest` value back into the effective label
  map.
- Force publish applies the same successful state transition as publish while
  skipping pipeline approval checks.
- Version-level `online` and `offline` toggles apply only to already-published
  versions: `online` transitions `offline` to `online`, `offline` transitions
  `online` to `offline`, and calling either operation on an unpublished or
  unknown status (`draft`, `reviewing`, `reviewed`, etc.) must return
  `INVALID_PARAM` without mutating version status, `onlineCnt`, working
  pointers, or serving indexes. For Prompt, Skill, and AgentSpec, calling
  `online` on an already-`online` version or `offline` on an already-`offline`
  version leaves version status and `onlineCnt` unchanged; other resource types
  define repeat-state handling in their type specs.
- Unless a type spec defines a deterministic refinement, a successful publish
  or online operation makes the target version `latest`. When the current
  latest version is deleted or taken offline, the default replacement is the
  greatest remaining online version; if no online version remains, the server
  removes `latest`. A type refinement must still keep `latest` server-managed,
  point it to an online version, and define deletion/offline fallback.
- The Agent type refines this rule only for its legacy A2A direct-online
  facade: `setAsLatest=false` may preserve the current valid pointer. Standard
  Agent publish and online operations still move `latest`, and deletion or
  offline of the current pointer selects the greatest remaining online Agent
  version. See the [Agent Management Spec](agent-management-spec.md) and the
  [A2A Agent Spec](a2a-agent-spec.md).
- The MCP type has the same kind of compatibility-only direct-online facade.
  A new historical-API Version becomes online immediately, and its legacy
  latest flag may preserve the current valid pointer. The historical update
  facade may also overwrite an existing exact Version as an audited
  exception; canonical draft/lifecycle APIs must never reuse this relaxation.
  Standard MCP publish, force-publish, and online operations move `latest`.
  Latest fallback chooses the greatest SemVer, then greatest numeric `vN`, then
  greatest stable case-sensitive string. See the
  [MCP Server Spec](mcp-server-spec.md).

Pipeline extension behavior is defined by the
[AI Publish Pipeline Plugin Spec](../plugin/ai-pipeline-plugin-spec.md). This
domain spec defines only how AI resource lifecycle reacts to pipeline results.

## 5. Labels

- `latest` is the reserved default label for the latest published version.
- `latest` is managed by the server. Manual label update requests may contain
  `latest` for compatibility, but the server must ignore the client-provided
  `latest` value and merge the current server-managed `latest` value into the
  effective labels.
- Labels map to version strings and must not point to `draft` or `reviewing`
  versions.
- Changing labels does not by itself mutate version content or version status.
- Runtime query by label must resolve the label at request time.

## 6. Delete Rules

- Deleting a version should remove the version row and type-owned storage for
  that version.
- Deleting a resource should remove metadata, all version rows, and all
  type-owned storage.
- Resource deletion must load every Version storage descriptor before mutating
  metadata. Storage cleanup must route through the provider persisted in each
  descriptor and attempt every referenced content object.
- After all descriptors are loaded, a type may first move the Resource and its
  Versions to a non-serving lifecycle state before converging an external
  compatibility projection and starting physical cleanup. Those retained rows
  are the durable retry anchor until cleanup completes.
- Metadata and Version rows must be deleted only after all referenced storage
  content is cleaned successfully. If any cleanup fails, the delete operation
  must report failure and preserve the rows and descriptors needed for retry.
- Delete operations should be idempotent only when the public API contract says
  missing resources are success.
- Deleting an online version should update `onlineCnt` or labels when the type
  implementation supports it.
- Type-owned physical cleanup required by a domain spec participates in the
  type storage-deletion callback and must finish before metadata rows are
  removed. In particular, MCP-owned Direct Naming cleanup and MCP Version
  Config cleanup use the same row-preservation rule: either failure reports the
  delete as incomplete and preserves Resource/Version rows and descriptors for
  retry. Ordinary referenced Services and client-owned Runtime state are not
  type-owned cleanup targets.

## 7. Trace And Counters

AI resource operations should emit trace/audit events for create draft, update
draft, submit, review approved/rejected, publish, force publish, online/offline,
delete, label update, description update, scope update, and download.

Trace plugin behavior is defined by the
[Trace Plugin Spec](../plugin/trace-plugin-spec.md). Counters are diagnostic
and must not define authorization or lifecycle state.

AI resource trace emission uses `AiResourceTraceEvent`. The default AI resource
trace plugin preserves the JSON line audit log in `ai-resource-trace.log` while
allowing external trace subscribers to consume the same events.

## 8. Evolution Note

Lifecycle states may be expanded as AI publishing workflows mature, for example
to support approval chains, staged rollout, policy evaluation, signing, or
artifact scanning. New states must define compatibility with existing
`draft`, `reviewing`, `reviewed`, `online`, and `offline` behavior.
