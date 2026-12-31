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

# Oracle Upgrade Guide

This guide covers upgrade notes for existing Oracle deployments that use Nacos.

## Group Capacity Cluster Row Upgrade

This section applies to Oracle deployments that upgrade from a version before
this fix, where the cluster-level `group_capacity` row was identified by an
empty `group_id`.

Oracle stores an empty string as `NULL`, so older versions stored the cluster
row with `group_id IS NULL`. Because `UNIQUE(group_id)` allows multiple `NULL`
values in Oracle, every configuration publish could insert another `NULL` row
and the capacity lookups never matched.

The Oracle datasource plugin now maps the empty cluster `group_id` parameter
to the non-empty sentinel `@cluster` (`@` cannot be a valid group name). No
migration SQL is required: when the `@cluster` row does not exist,
`insertAndUpdateClusterUsage` inserts it and initializes `usage` from
`COUNT(*)` of `config_info` before applying the increment or decrement.

### Impact on Existing Data

- Existing `group_id IS NULL` rows are no longer read or updated by Nacos. They
  remain in `group_capacity` as obsolete records.
- Customized cluster-level capacity limits (`quota`, `max_size`,
  `max_aggr_count`, `max_aggr_size`) stored in an old `NULL` row are **not**
  migrated automatically. The new `@cluster` row starts with `quota = 0` and
  related limits `0`, which means "use the default values" from the
  configuration. Re-apply customized cluster limits after upgrading if needed by
  updating the `@cluster` row directly (the capacity API rejects `@cluster` as an
  invalid group name), for example:
  ```sql
  UPDATE group_capacity
  SET quota = <quota>, max_size = <max_size>,
      max_aggr_count = <max_aggr_count>, max_aggr_size = <max_aggr_size>
  WHERE group_id = '@cluster';
  ```
- `usage` does not need to be migrated: it is rebuilt from `config_info` when
  the `@cluster` row is inserted, and periodic `correctUsage` keeps it accurate.

### Identifying and Cleaning Up Obsolete Rows

List the obsolete rows before upgrading or after the first start:

```sql
SELECT id, group_id, quota, usage, max_size, max_aggr_count, max_aggr_size, gmt_modified
FROM group_capacity
WHERE group_id IS NULL
ORDER BY id;
```

If none of those rows contains customized limits that must be preserved, they
can be removed manually after backing up the table:

```sql
DELETE FROM group_capacity WHERE group_id IS NULL;
```

This cleanup is optional. Leaving the rows in place does not break Nacos and
does not cause new rows to be inserted repeatedly.

### Upgrade and Rollback Precautions

- Back up `group_capacity` before upgrading or rolling back.
- Do not run old and new Nacos server versions against the same Oracle database
  for a long period:
  - old nodes still query and update the cluster row with `group_id = ''`,
    which cannot match the new `@cluster` row, so they keep inserting new
    `NULL` rows;
  - old nodes' periodic usage correction treats the `@cluster` row as a normal
    group and recalculates its usage from configurations in group
    `@cluster`, which can incorrectly reset the cluster usage to `0`.
- To roll back all nodes to an older Nacos version, stop the new nodes first.
  Leaving the `@cluster` row in place is safe because old code cannot match the
  sentinel (it behaves as before); optionally normalize the row to match the
  previous data layout:
  ```sql
  UPDATE group_capacity SET group_id = NULL WHERE group_id = '@cluster';
  ```
- When data is migrated from Oracle to another database, normalize the
  sentinel on the new database after importing the data and before starting
  Nacos:
  ```sql
  UPDATE group_capacity SET group_id = '' WHERE group_id = '@cluster';
  ```
