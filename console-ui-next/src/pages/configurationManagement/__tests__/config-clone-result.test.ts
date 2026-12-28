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

import { describe, expect, it } from 'vitest';
import { getConfigCloneError } from '../config-clone-result';

const sourceMissing = 'The source configuration could not be found. Refresh the list and try again.';
const fallback = 'Clone failed';

describe('getConfigCloneError', () => {
  it('uses the clone-specific message for a missing source without changing the server message', () => {
    const result = { code: 100005, message: 'Imported file data is empty' };

    expect(getConfigCloneError(result, sourceMissing, fallback)).toBe(sourceMissing);
    expect(result.message).toBe('Imported file data is empty');
  });

  it('preserves the server message for other business failures', () => {
    expect(getConfigCloneError({ code: 403, message: 'Permission denied' }, sourceMissing, fallback))
      .toBe('Permission denied');
  });

  it('uses the fallback for a failure without a server message', () => {
    expect(getConfigCloneError({ code: 403, message: '' }, sourceMissing, fallback)).toBe(fallback);
  });

  it('allows a successful clone business response', () => {
    expect(getConfigCloneError({ code: 0, message: 'success' }, sourceMissing, fallback)).toBeUndefined();
  });
});
