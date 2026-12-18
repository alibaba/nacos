/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

-- Oracle upgrade script for deployments that created the cluster-level
-- group_capacity row with group_id = ''.
--
-- Oracle stores an empty string as NULL, so the cluster-level row is stored
-- with group_id IS NULL. UNIQUE(group_id) allows multiple NULLs in Oracle, and
-- older Nacos versions inserted a new NULL row on every publish because
-- "WHERE group_id = ''" never matched. The cluster-level row now uses the
-- non-empty sentinel '@cluster'.
--
-- Review and back up group_capacity before applying this script.
--
-- The sentinel is Oracle-specific. If the data is later migrated from Oracle
-- to another database, normalize it back before starting Nacos on the new
-- database:
--   UPDATE group_capacity SET group_id = '' WHERE group_id = '@cluster';

-- Remove legacy rows when a '@cluster' row already exists.
DELETE FROM group_capacity
WHERE group_id IS NULL
  AND EXISTS (SELECT 1 FROM group_capacity WHERE group_id = '@cluster');

-- Keep only the earliest row when several legacy NULL rows exist.
DELETE FROM group_capacity
WHERE group_id IS NULL
  AND id NOT IN (SELECT MIN(id) FROM group_capacity WHERE group_id IS NULL);

UPDATE group_capacity SET group_id = '@cluster' WHERE group_id IS NULL;
