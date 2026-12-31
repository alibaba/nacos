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
import { isValidSharedConfig } from '../shared-config';

describe('MCP shared configuration', () => {
  it('accepts nested settings without rewriting comments or whitespace', () => {
    const content = '# routing\nroutes:\n  - region: west\n';
    const config = { format: 'yaml', content } as const;
    expect(isValidSharedConfig(config)).toBe(true);
    expect(config.content).toBe(content);
    expect(isValidSharedConfig({ format: 'json', content: '{"routes":[1,2]}' })).toBe(true);
  });

  it('allows clearing but rejects malformed documents and non-object roots', () => {
    for (const format of ['json', 'yaml'] as const) {
      expect(isValidSharedConfig({ format, content: '  \n' })).toBe(true);
      for (const content of ['null', '[1]', 'true', '{', 'a: 1\n---\nb: 2']) {
        expect(isValidSharedConfig({ format, content })).toBe(false);
      }
    }
    expect(isValidSharedConfig({ format: 'json', content: 'name: example' })).toBe(false);
    expect(isValidSharedConfig({ format: 'yaml', content: 'a: 1\na: 2' })).toBe(false);
  });
});
