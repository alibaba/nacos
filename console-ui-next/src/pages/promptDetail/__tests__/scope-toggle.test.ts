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

const PAGE_SOURCE = fs.readFileSync(path.resolve(__dirname, '../index.tsx'), 'utf-8');
const API_SOURCE = fs.readFileSync(path.resolve(__dirname, '../../../api/prompt.ts'), 'utf-8');

describe('Prompt visibility scope control', () => {
  it('renders the shared scope control with PUBLIC/PRIVATE labels', () => {
    expect(PAGE_SOURCE).toContain(
      "import { AiResourceStatusControls } from '@/components/ai/AiResourceStatusControls';",
    );
    expect(PAGE_SOURCE).toContain("publicLabel={t('prompt.scopePublic')}");
    expect(PAGE_SOURCE).toContain("privateLabel={t('prompt.scopePrivate')}");
    expect(PAGE_SOURCE).toContain('scope={meta?.scope || \'PRIVATE\'}');
    expect(PAGE_SOURCE).toContain('onScopeChange={handleToggleScope}');
  });

  it('updates the scope through the console prompt API', () => {
    expect(API_SOURCE).toContain('updateScope:');
    expect(API_SOURCE).toContain('`${BASE}/scope`');
    expect(PAGE_SOURCE).toContain(
      'promptApi.updateScope({ promptKey, namespaceId, scope: newScope })',
    );
  });

  it('disables the control while updating or without write permission', () => {
    expect(PAGE_SOURCE).toContain('scopeDisabled={scopeToggling || meta?.writable === false}');
  });
});
