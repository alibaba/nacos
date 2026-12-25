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

import type { ConfigBatchResult } from '@/types/config';

export type ConfigBatchOperation = 'import' | 'clone';

export function summarizeConfigBatchResult(data?: ConfigBatchResult | null) {
  const failed = data?.failData ?? [];
  const stoppedAt = failed[0];
  const skipped = data?.skipData ?? [];
  const skipCount = data?.skipCount ?? skipped.length;
  const unrecognized = data?.unrecognizedData ?? [];

  return {
    written: data?.succCount ?? 0,
    failed,
    stoppedAt,
    // After an abort the API reports unprocessed entries in the same fields used by SKIP.
    skipped: stoppedAt ? [] : skipped,
    skippedCount: stoppedAt ? 0 : skipCount,
    unprocessed: stoppedAt ? skipped : [],
    unprocessedCount: stoppedAt ? skipCount : 0,
    unrecognized,
    unrecognizedCount: data?.unrecognizedCount ?? unrecognized.length,
  };
}

export type ConfigBatchSummary = ReturnType<typeof summarizeConfigBatchResult>;
