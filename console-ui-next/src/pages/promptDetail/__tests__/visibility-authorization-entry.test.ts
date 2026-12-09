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

import { createElement } from 'react';
import { renderToStaticMarkup } from 'react-dom/server';
import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it, vi } from 'vitest';
import { AiResourceStatusControls } from '@/components/ai/AiResourceStatusControls';
import {
  submitVisibilityAction,
  type SubmitVisibilityActionOptions,
} from '@/components/ai/visibility-authorization';
import { TooltipProvider } from '@/components/ui/tooltip';
import { canManagePromptVisibility, getPromptVisibilityTarget } from '../visibility-entry';

const PAGE_SOURCE = fs.readFileSync(path.resolve(__dirname, '../index.tsx'), 'utf-8');

function renderEntry(
  globalAdmin: boolean | undefined,
  username: string | null | undefined,
  owner: string | null | undefined,
): string {
  const canManage = canManagePromptVisibility(globalAdmin, username, owner);
  return renderToStaticMarkup(createElement(
    TooltipProvider,
    null,
    createElement(AiResourceStatusControls, {
      enabled: true,
      enabledLabel: 'Enabled',
      disabledLabel: 'Disabled',
      publicLabel: 'Public',
      privateLabel: 'Private',
      scope: 'PRIVATE',
      visibilityLabel: canManage ? 'Permissions' : undefined,
      visibilityTooltip: canManage ? 'Manage permissions' : undefined,
      onVisibilityClick: canManage ? vi.fn() : undefined,
    }),
  ));
}

function options(
  override: Partial<SubmitVisibilityActionOptions> = {},
): SubmitVisibilityActionOptions {
  return {
    namespaceId: 'public',
    resourceType: 'prompt',
    resourceName: 'prompt-key',
    username: 'reader',
    action: 'r',
    operation: 'grant',
    grant: vi.fn(async () => undefined),
    revoke: vi.fn(async () => undefined),
    onSuccess: vi.fn(async () => undefined),
    onClose: vi.fn(),
    onError: vi.fn(),
    usernameRequiredMessage: 'username required',
    failureMessage: 'request failed',
    ...override,
  };
}

describe('Prompt visibility authorization entry', () => {
  it('is available to the owner and global administrator only', () => {
    expect(renderEntry(true, 'admin', 'owner')).toContain('Permissions');
    expect(renderEntry(false, 'owner', 'owner')).toContain('Permissions');
    expect(renderEntry(false, 'other', 'owner')).not.toContain('Permissions');
    expect(renderEntry(false, undefined, 'owner')).not.toContain('Permissions');
  });

  it('keeps ordinary API permissions and visibility grants separate from the entry gate', () => {
    // Entry management is limited to the owner or global administrator.
    // Neither an ordinary API READ/WRITE permission nor a resource-level visibility
    // grant may turn another user into an entry manager.
    for (const username of ['ordinary-writer', 'visibility-grantee-with-rw']) {
      expect(canManagePromptVisibility(false, username, 'owner')).toBe(false);
      expect(renderEntry(false, username, 'owner')).not.toContain('Permissions');
    }
  });

  it('wires the entry to the current Prompt detail and refreshes governance on success', () => {
    expect(PAGE_SOURCE).toContain(
      'canManagePromptVisibility(globalAdmin, username, meta?.owner)',
    );
    expect(PAGE_SOURCE).toContain('getPromptVisibilityTarget(namespaceId, promptKey)');
    expect(PAGE_SOURCE).toContain('visibilityLabel={canManageVisibility');
    expect(PAGE_SOURCE).toContain('onVisibilityClick={canManageVisibility');
    expect(PAGE_SOURCE).toContain('{...visibilityTarget}');
    expect(PAGE_SOURCE).toContain('onSuccess={loadGovernance}');
  });

  it('derives the current Prompt namespace, resource type and key', () => {
    expect(getPromptVisibilityTarget('public', 'prompt-key')).toEqual({
      namespaceId: 'public',
      resourceType: 'prompt',
      resourceName: 'prompt-key',
    });
  });

  it('grants against the current Prompt target and refreshes the detail', async () => {
    const grant = vi.fn(async () => undefined);
    const onSuccess = vi.fn(async () => undefined);
    const onClose = vi.fn();
    const current = options({ grant, onSuccess, onClose });

    await expect(submitVisibilityAction(current)).resolves.toBe(true);

    expect(grant).toHaveBeenCalledWith({
      namespaceId: 'public',
      resourceType: 'prompt',
      resourceName: 'prompt-key',
      username: 'reader',
      action: 'r',
    });
    expect(onSuccess).toHaveBeenCalledTimes(1);
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(current.onError).not.toHaveBeenCalled();
  });

  it('revokes against the same target and action', async () => {
    const revoke = vi.fn(async () => undefined);
    const grant = vi.fn(async () => undefined);
    const current = options({ operation: 'revoke', action: 'w', revoke, grant });

    await expect(submitVisibilityAction(current)).resolves.toBe(true);

    expect(revoke).toHaveBeenCalledWith({
      namespaceId: 'public',
      resourceType: 'prompt',
      resourceName: 'prompt-key',
      username: 'reader',
      action: 'w',
    });
    expect(grant).not.toHaveBeenCalled();
  });

  it('keeps username validation inside the dialog without calling the API', async () => {
    const current = options({ username: '   ' });

    await expect(submitVisibilityAction(current)).resolves.toBe(false);

    expect(current.onError).toHaveBeenCalledWith('username required');
    expect(current.grant).not.toHaveBeenCalled();
    expect(current.onSuccess).not.toHaveBeenCalled();
    expect(current.onClose).not.toHaveBeenCalled();
  });

  it('surfaces authorization failures and does not refresh or close', async () => {
    const error = Object.assign(new Error('Request failed'), {
      response: { data: { data: 'No permission to modify prompt: prompt-key' } },
    });
    const current = options({ grant: vi.fn(async () => Promise.reject(error)) });

    await expect(submitVisibilityAction(current)).resolves.toBe(false);

    expect(current.onError).toHaveBeenCalledWith(
      'No permission to modify prompt: prompt-key',
    );
    expect(current.onSuccess).not.toHaveBeenCalled();
    expect(current.onClose).not.toHaveBeenCalled();
  });

  it('surfaces validation failures from the backend inside the dialog', async () => {
    const error = Object.assign(new Error('Bad request'), {
      response: { data: { message: 'Parameter scope must be PUBLIC or PRIVATE' } },
    });
    const current = options({ grant: vi.fn(async () => Promise.reject(error)) });

    await expect(submitVisibilityAction(current)).resolves.toBe(false);

    expect(current.onError).toHaveBeenCalledWith(
      'Parameter scope must be PUBLIC or PRIVATE',
    );
    expect(current.onSuccess).not.toHaveBeenCalled();
    expect(current.onClose).not.toHaveBeenCalled();
  });

  it('falls back to the generic failure message when the response has no detail', async () => {
    const current = options({ grant: vi.fn(async () => Promise.reject(new Error(''))) });

    await expect(submitVisibilityAction(current)).resolves.toBe(false);

    expect(current.onError).toHaveBeenCalledWith('request failed');
    expect(current.onSuccess).not.toHaveBeenCalled();
  });
});
