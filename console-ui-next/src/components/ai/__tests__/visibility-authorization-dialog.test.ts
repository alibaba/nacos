import { describe, expect, it } from 'vitest';
import fs from 'fs';
import path from 'path';

const SOURCE = fs.readFileSync(
  path.resolve(__dirname, '../VisibilityAuthorizationDialog.tsx'),
  'utf-8',
);
const ACTION_SOURCE = fs.readFileSync(
  path.resolve(__dirname, '../visibility-authorization.ts'),
  'utf-8',
);

describe('VisibilityAuthorizationDialog source contract', () => {
  it('derives resource identity from props and keeps those fields read-only', () => {
    expect(SOURCE).toContain('namespaceId,');
    expect(SOURCE).toContain('resourceType,');
    expect(SOURCE).toContain('resourceName,');
    expect(SOURCE).toContain('<Input value={namespaceId} disabled />');
    expect(SOURCE).toContain('<Input value={resourceType} disabled />');
    expect(SOURCE).toContain('<Input value={resourceName} disabled />');
  });

  it('uses only the visibility grant API and never generic role or permission APIs', () => {
    expect(SOURCE).toContain('grant: authApi.grantVisibility');
    expect(SOURCE).toContain('revoke: authApi.revokeVisibility');
    expect(SOURCE).toContain('authApi.listUsers(');
    expect(SOURCE).toContain("{ pageNo: 1, pageSize: 500, search: 'blur' }");
    expect(SOURCE).toContain('{ silentError: true }');
    expect(SOURCE).not.toContain('createRole');
    expect(SOURCE).not.toContain('createPermission');
    expect(SOURCE).not.toContain('deletePermission');
  });

  it('lets operators search and select usernames like other authority dialogs', () => {
    expect(SOURCE).toContain("import { ComboInput } from '@/components/ui/combo-input'");
    expect(SOURCE).toContain('<ComboInput');
    expect(SOURCE).toContain('options={users.map((user) => ({ value: user.username, label: user.username }))}');
    expect(SOURCE).toContain("placeholder={t('authority.selectUserPlaceholder')}");
  });

  it('supports explicit grant and revoke operations with read/read-write actions', () => {
    expect(ACTION_SOURCE).toContain("export type VisibilityOperation = 'grant' | 'revoke';");
    expect(SOURCE).toContain('<SelectItem value="r">');
    expect(SOURCE).toContain('<SelectItem value="w">');
    expect(SOURCE).toContain('<SelectItem value="grant">');
    expect(SOURCE).toContain('<SelectItem value="revoke">');
  });

  it('shows validation or authorization failures inside the dialog', () => {
    expect(SOURCE).toContain('onError: setError');
    expect(SOURCE).toContain('{error && (');
    expect(ACTION_SOURCE).toContain('options.onError(options.usernameRequiredMessage)');
  });

  it('uses backend error detail for permission denial and unsupported-plugin feedback', () => {
    expect(ACTION_SOURCE).toContain('const detail = response?.data?.data');
    expect(ACTION_SOURCE).toContain("typeof detail === 'string' && detail.trim()");
    expect(ACTION_SOURCE).toContain('const message = response?.data?.message');
    expect(ACTION_SOURCE).toContain(
      'options.onError(getVisibilityErrorMessage(error) || options.failureMessage)',
    );
  });

  it('keeps unsupported-plugin failures local to the dialog instead of breaking the page', () => {
    expect(ACTION_SOURCE).toContain('} catch (error) {');
    expect(ACTION_SOURCE).toContain('options.onError(');
    expect(ACTION_SOURCE).toContain('await options.onSuccess?.();');
    expect(ACTION_SOURCE).toContain('options.onClose();');
  });
});
