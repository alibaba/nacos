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

import type { ConfigCreateData, ConfigHistoryDetail, ConfigType } from '@/types/config';

export function buildRollbackPayload(history: ConfigHistoryDetail, namespaceId: string): ConfigCreateData {
  const payload: ConfigCreateData = {
    dataId: history.dataId,
    groupName: history.groupName,
    content: history.content,
    namespaceId,
    type: history.type || 'text',
    appName: history.appName,
  };

  try {
    const extInfo = JSON.parse(history.extInfo || 'null') as {
      type?: ConfigType;
      config_tags?: string;
      c_desc?: string;
    } | null;
    if (extInfo && typeof extInfo === 'object' && !Array.isArray(extInfo)) {
      payload.type = extInfo.type || payload.type;
      // An empty value clears metadata on publish. Omission leaves it in place.
      payload.configTags = extInfo.config_tags ?? '';
      payload.desc = extInfo.c_desc ?? '';
    }
  } catch {
    // Keep existing metadata when the history extension cannot be read.
  }

  return payload;
}
