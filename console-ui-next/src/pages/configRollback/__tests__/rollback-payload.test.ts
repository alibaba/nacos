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

import qs from 'qs';
import { describe, expect, it } from 'vitest';
import type { ConfigHistoryDetail } from '@/types/config';
import { buildRollbackPayload } from '../rollback-payload';

const history: ConfigHistoryDetail = {
  id: '1',
  dataId: 'example.properties',
  groupName: 'DEFAULT_GROUP',
  content: 'generation=old',
  appName: 'example',
  md5: '',
  type: 'text',
  srcUser: '',
  srcIp: '',
  opType: 'U',
  publishType: '',
  extInfo: '{"type":"properties"}',
  createdTime: '',
  modifyTime: '',
};

describe('buildRollbackPayload', () => {
  it('sends empty metadata fields when they are absent from the snapshot', () => {
    const params = new URLSearchParams(qs.stringify(buildRollbackPayload(history, 'public')));

    expect(params.get('content')).toBe('generation=old');
    expect(params.get('type')).toBe('properties');
    expect(params.get('configTags')).toBe('');
    expect(params.get('desc')).toBe('');
  });

  it('restores a snapshot with tags and a description', () => {
    const snapshot = { ...history, extInfo: '{"config_tags":"old,stable","c_desc":"old description"}' };

    expect(buildRollbackPayload(snapshot, 'public')).toMatchObject({
      configTags: 'old,stable',
      desc: 'old description',
    });
  });

  it.each(['', '{'])('omits metadata when the history extension is %j', (extInfo) => {
    const payload = buildRollbackPayload({ ...history, extInfo }, 'public');

    expect(payload).not.toHaveProperty('configTags');
    expect(payload).not.toHaveProperty('desc');
  });
});
