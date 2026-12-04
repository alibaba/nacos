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

const SOURCE = fs.readFileSync(path.resolve(__dirname, '../index.tsx'), 'utf-8');

describe('Prompt visibility authorization entry', () => {
  it('shows the entry only for the resource owner or a global administrator', () => {
    expect(SOURCE).toContain('const { globalAdmin, username } = useAuthStore();');
    expect(SOURCE).toContain('const canManageVisibility = globalAdmin || meta?.owner === username;');
    expect(SOURCE).toContain('visibilityLabel={canManageVisibility');
    expect(SOURCE).toContain('onVisibilityClick={canManageVisibility');
  });

  it('derives the visibility resource identity from the prompt detail page', () => {
    expect(SOURCE).toContain('<VisibilityAuthorizationDialog');
    expect(SOURCE).toContain('namespaceId={namespaceId}');
    expect(SOURCE).toContain('resourceType="prompt"');
    expect(SOURCE).toContain('resourceName={promptKey}');
    expect(SOURCE).toContain('onSuccess={loadGovernance}');
  });
});
