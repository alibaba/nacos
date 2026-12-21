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
import fs from 'node:fs';
import path from 'node:path';

const SOURCE = fs.readFileSync(path.resolve(__dirname, '../PromptCard.tsx'), 'utf-8');

describe('PromptCard visibility scope', () => {
  it('renders the list scope metadata with PUBLIC/PRIVATE labels', () => {
    expect(SOURCE).toContain('prompt.scope');
    expect(SOURCE).toContain("prompt.scope === 'PUBLIC'");
    expect(SOURCE).toContain("t('prompt.scopePublic')");
    expect(SOURCE).toContain("t('prompt.scopePrivate')");
  });
});
