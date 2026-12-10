import { describe, expect, it } from 'vitest';

import {
  buildCopilotConfigPayload,
  changedLegacyFields,
  changedSelection,
  isConnectionUsable,
  isInvalidMaskedApiKeyEdit,
  isSelectionOverriddenByDeployment,
  isStoredSelectionNotEffective,
  resolveInitialSelection,
  type CopilotConnectionInfo,
} from '../copilot-config';

const deploymentConnection: CopilotConnectionInfo = {
  name: 'prod-qwen',
  source: 'DEPLOYMENT',
  enabled: true,
  available: true,
};

const legacyConnection: CopilotConnectionInfo = {
  name: 'legacy',
  source: 'LEGACY',
  enabled: true,
  available: true,
  apiKeyConfigured: true,
};

describe('copilot config payload', () => {
  describe.each([
    { name: 'missing runtime table', connections: undefined },
    { name: 'empty runtime table', connections: [] },
    { name: 'deployment-only table', connections: [deploymentConnection] },
    {
      name: 'deployment connection replacing legacy',
      connections: [{ ...deploymentConnection, name: 'legacy' }],
    },
  ])('$name', ({ connections }) => {
    it('submits legacy key and model updates independently of runtime entries', () => {
      expect(
        buildCopilotConfigPayload({
          selectedConnection: '',
          connections,
          apiKey: 'local-test-key',
          model: 'qwen-max',
        })
      ).toEqual({ selectedConnection: '', apiKey: 'local-test-key', model: 'qwen-max' });
    });

    it('keeps the masked stored key when submitting a model update', () => {
      expect(
        buildCopilotConfigPayload({
          selectedConnection: '',
          connections,
          apiKey: 'st******ey',
          model: 'qwen-plus',
        })
      ).toEqual({ selectedConnection: '', apiKey: 'st******ey', model: 'qwen-plus' });
    });

    it('submits blank legacy fields to clear stored values', () => {
      expect(
        buildCopilotConfigPayload({
          selectedConnection: '',
          connections,
          apiKey: '',
          model: '',
        })
      ).toEqual({ selectedConnection: '', apiKey: '', model: '' });
    });
  });

  it('omits unsubmitted legacy fields rather than clearing them', () => {
    expect(buildCopilotConfigPayload({ selectedConnection: '', apiKey: 'local-test-key' }))
      .toEqual({ selectedConnection: '', apiKey: 'local-test-key' });
    expect(buildCopilotConfigPayload({ selectedConnection: '', model: 'qwen-max' }))
      .toEqual({ selectedConnection: '', model: 'qwen-max' });
  });

  it('submits the legacy api key and model when a legacy connection is visible', () => {
    expect(
      buildCopilotConfigPayload({
        selectedConnection: '',
        connections: [deploymentConnection, legacyConnection],
        apiKey: 'st******ey',
        model: 'qwen-plus',
      })
    ).toEqual({ selectedConnection: '', apiKey: 'st******ey', model: 'qwen-plus' });
  });

  it('clears the selection with an empty value and trims explicit names', () => {
    expect(
      buildCopilotConfigPayload({
        selectedConnection: '  ',
        connections: [deploymentConnection],
      })
    ).toEqual({ selectedConnection: '' });

    expect(
      buildCopilotConfigPayload({
        selectedConnection: '  prod-qwen  ',
        connections: [deploymentConnection],
      })
    ).toEqual({ selectedConnection: 'prod-qwen' });
  });

  it('keeps an unchanged masked legacy key so the backend preserves it', () => {
    expect(
      buildCopilotConfigPayload({
        selectedConnection: 'legacy',
        connections: [legacyConnection],
        apiKey: 'te******34',
        model: 'qwen-turbo',
      }).apiKey
    ).toBe('te******34');
  });

  it('treats only enabled and available connections as usable', () => {
    expect(isConnectionUsable(deploymentConnection)).toBe(true);
    expect(isConnectionUsable({ ...deploymentConnection, enabled: false })).toBe(false);
    expect(isConnectionUsable({ ...deploymentConnection, available: false })).toBe(false);
  });

  it('reports a deployment-owned selection regardless of the stored value', () => {
    expect(
      isSelectionOverriddenByDeployment({
        selectedConnection: 'alpha',
        effectiveSelectedConnection: 'beta',
        selectedConnectionSource: 'DEPLOYMENT',
      })
    ).toBe(true);
    expect(
      isSelectionOverriddenByDeployment({
        selectedConnection: '',
        effectiveSelectedConnection: 'beta',
        selectedConnectionSource: 'DEPLOYMENT',
      })
    ).toBe(true);
    expect(
      isSelectionOverriddenByDeployment({
        selectedConnection: 'alpha',
        effectiveSelectedConnection: 'alpha',
        selectedConnectionSource: 'STORED',
      })
    ).toBe(false);
    expect(isSelectionOverriddenByDeployment({})).toBe(false);
  });
});

describe('stored selection preservation', () => {
  it('keeps a stored selection that is missing or unusable for diagnostics', () => {
    expect(resolveInitialSelection({ selectedConnection: 'gone' })).toBe('gone');
    expect(resolveInitialSelection({
      selectedConnection: 'legacy',
      connections: [{ name: 'legacy', enabled: true, available: false }],
    })).toBe('legacy');
    expect(resolveInitialSelection({})).toBe('');
  });

  it.each([
    { source: 'STORED' as const, stored: 'prod-qwen', effective: 'prod-qwen', mismatch: false },
    { source: 'NONE' as const, stored: 'prod-qwen', effective: '', mismatch: true },
    { source: 'NONE' as const, stored: '', effective: '', mismatch: false },
  ])('reports a generic mismatch for $source with stored="$stored"', ({ source, stored, effective, mismatch }) => {
    const config = {
      selectedConnection: stored,
      effectiveSelectedConnection: effective,
      selectedConnectionSource: source,
    };
    expect(isStoredSelectionNotEffective(config)).toBe(mismatch);
    expect(isSelectionOverriddenByDeployment(config)).toBe(false);
    const selection = resolveInitialSelection(config);
    expect(selection).toBe(stored);
    expect(buildCopilotConfigPayload({
      selectedConnection: changedSelection(selection, selection),
      model: 'qwen-max',
    })).toEqual({ model: 'qwen-max' });
  });

  it('does not infer a generic mismatch from missing metadata or a deployment-owned selection', () => {
    expect(isStoredSelectionNotEffective({ selectedConnection: 'prod-qwen' })).toBe(false);
    expect(isStoredSelectionNotEffective({
      selectedConnection: 'prod-qwen',
      effectiveSelectedConnection: 'alpha',
      selectedConnectionSource: 'DEPLOYMENT',
    })).toBe(false);
  });

  it('omits the selection when the form still holds the stored value', () => {
    expect(changedSelection('legacy', 'legacy')).toBeUndefined();
    expect(changedSelection('', '')).toBeUndefined();
    expect(changedSelection('legacy', '')).toBe('');
    expect(changedSelection('', 'prod-qwen')).toBe('prod-qwen');
  });

  it('does not submit an unchanged selection with an unrelated field update', () => {
    expect(
      buildCopilotConfigPayload({
        selectedConnection: changedSelection('legacy', 'legacy'),
        apiKey: 'local-test-key',
      })
    ).toEqual({ apiKey: 'local-test-key' });
  });
});

describe('masked API key edit validation', () => {
  it.each([
    { name: 'unchanged mask', current: 'st******ey', invalid: false },
    { name: 'edited prefix', current: 'new******ey', invalid: true },
    { name: 'edited suffix', current: 'st******new', invalid: true },
    { name: 'only mask remains', current: '******', invalid: true },
    { name: 'complete replacement', current: 'new-key', invalid: false },
    { name: 'cleared key', current: '', invalid: false },
    { name: 'fewer than six stars', current: 'new*****key', invalid: false },
  ])('validates $name', ({ current, invalid }) => {
    expect(isInvalidMaskedApiKeyEdit('st******ey', current)).toBe(invalid);
  });

  it('rejects a newly entered masked value even when no stored key was loaded', () => {
    expect(isInvalidMaskedApiKeyEdit(undefined, 'new******key')).toBe(true);
    expect(isInvalidMaskedApiKeyEdit('', 'new******key')).toBe(true);
  });
});

describe('changed legacy fields', () => {
  it('omits untouched fields so loaded defaults are never persisted', () => {
    const loaded = { apiKey: '', model: 'qwen-turbo' };
    expect(changedLegacyFields(loaded, { ...loaded })).toEqual({});
    expect(
      buildCopilotConfigPayload({
        selectedConnection: 'prod-qwen',
        connections: [deploymentConnection],
        ...changedLegacyFields(loaded, { ...loaded }),
      })
    ).toEqual({ selectedConnection: 'prod-qwen' });
  });

  it('omits an untouched masked key instead of declaring the placeholder', () => {
    const loaded = { apiKey: 'st******ey', model: 'qwen-plus' };
    expect(changedLegacyFields(loaded, { ...loaded })).toEqual({});
    expect(
      buildCopilotConfigPayload({
        selectedConnection: '',
        ...changedLegacyFields(loaded, { apiKey: 'st******ey', model: 'qwen-plus' }),
      })
    ).toEqual({ selectedConnection: '' });
  });

  it('submits only the field the user edited', () => {
    const loaded = { apiKey: 'st******ey', model: 'qwen-turbo' };
    expect(changedLegacyFields(loaded, { apiKey: 'new-key', model: 'qwen-turbo' }))
      .toEqual({ apiKey: 'new-key' });
    expect(changedLegacyFields(loaded, { apiKey: 'st******ey', model: 'qwen-max' }))
      .toEqual({ model: 'qwen-max' });
  });

  it('submits a cleared key so the stored value is removed', () => {
    const loaded = { apiKey: 'st******ey', model: 'qwen-turbo' };
    expect(changedLegacyFields(loaded, { apiKey: '', model: 'qwen-turbo' }))
      .toEqual({ apiKey: '' });
  });

  it('ignores fields the form does not hold', () => {
    expect(changedLegacyFields({ apiKey: 'st******ey', model: 'qwen-turbo' }, {})).toEqual({});
  });
});
