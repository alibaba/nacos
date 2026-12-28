// @vitest-environment happy-dom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const toastError = vi.fn();

vi.mock('sonner', () => ({
  toast: { error: toastError, success: vi.fn() },
}));
vi.mock('@/locales', () => ({
  default: { t: (key: string) => key },
}));

const { default: client } = await import('../client');
const { authApi } = await import('../auth');

function denyWith403() {
  client.defaults.adapter = async (config) => {
    const error = new Error('Request failed with status code 403') as Error & {
      config: unknown;
      response: unknown;
    };
    error.config = config;
    error.response = {
      status: 403,
      statusText: 'Forbidden',
      headers: {},
      config,
      data: { code: 403, message: 'access denied!', data: null },
    };
    throw error;
  };
}

describe('console HTTP client silent error handling', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    localStorage.clear();
    denyWith403();
  });

  afterEach(() => {
    delete (client.defaults as { adapter?: unknown }).adapter;
  });

  it('suppresses the global permission toast for silent user suggestions', async () => {
    await expect(
      authApi.listUsers({ pageNo: 1, pageSize: 500, search: 'blur' }, { silentError: true }),
    ).rejects.toThrow();
    expect(toastError).not.toHaveBeenCalled();
  });

  it('still shows the permission toast for non-silent permission failures', async () => {
    await expect(
      authApi.listUsers({ pageNo: 1, pageSize: 500, search: 'blur' }),
    ).rejects.toThrow();
    expect(toastError).toHaveBeenCalledWith('common.noPermission');
  });

  it('still reports grant failures globally', async () => {
    await expect(
      authApi.grantVisibility({
        namespaceId: 'public',
        resourceType: 'skill',
        resourceName: 'demo-skill',
        username: 'alice',
        action: 'r',
      }),
    ).rejects.toThrow();
    expect(toastError).toHaveBeenCalledWith('common.noPermission');
  });
});
