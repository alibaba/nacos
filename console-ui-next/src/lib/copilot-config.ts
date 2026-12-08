export type CopilotConnectionSource = 'DEPLOYMENT' | 'LEGACY';

export type CopilotCredentialSource = 'ENVIRONMENT' | 'DEPLOYMENT' | 'CONSOLE';

export type CopilotSelectionSource = 'DEPLOYMENT' | 'STORED' | 'NONE';

export interface CopilotConnectionInfo {
  name: string;
  providerId?: string;
  displayName?: string;
  model?: string;
  source?: CopilotConnectionSource;
  enabled?: boolean;
  available?: boolean;
  unavailableReason?: string;
  apiKeyConfigured?: boolean;
  actualSource?: CopilotCredentialSource | null;
}

export interface CopilotConfigView {
  apiKey?: string;
  model?: string;
  studioUrl?: string;
  studioProject?: string;
  selectedConnection?: string;
  effectiveSelectedConnection?: string;
  selectedConnectionSource?: CopilotSelectionSource;
  activeConnection?: string;
  connections?: CopilotConnectionInfo[];
}

export interface CopilotConfigPayload {
  selectedConnection?: string;
  apiKey?: string;
  model?: string;
}

interface CopilotConfigPayloadInput {
  selectedConnection?: string;
  connections?: CopilotConnectionInfo[];
  apiKey?: string;
  model?: string;
}

export function isConnectionUsable(connection: CopilotConnectionInfo): boolean {
  return connection.enabled !== false && connection.available !== false;
}

export function isSelectionOverriddenByDeployment(config: CopilotConfigView): boolean {
  return (config.selectedConnectionSource ?? 'NONE').toUpperCase() === 'DEPLOYMENT';
}

export function isStoredSelectionNotEffective(config: CopilotConfigView): boolean {
  // NONE does not identify the cause; report the mismatch without attributing it to deployment.
  return config.selectedConnectionSource === 'NONE'
    && Boolean(config.selectedConnection)
    && !config.effectiveSelectedConnection;
}

export function isInvalidMaskedApiKeyEdit(loaded: string | undefined, current: string): boolean {
  // The backend treats any value containing this marker as a masked placeholder, not a new key.
  return current !== loaded && current.includes('******');
}

export interface CopilotLegacyFieldState {
  apiKey?: string;
  model?: string;
}

/**
 * Only fields the user actually edited are submitted, so an untouched form never persists
 * loaded defaults or masked placeholders as new declarations.
 */
export function changedLegacyFields(
  loaded: CopilotLegacyFieldState,
  current: CopilotLegacyFieldState
): CopilotLegacyFieldState {
  const changed: CopilotLegacyFieldState = {};
  if (current.apiKey !== undefined && current.apiKey !== loaded.apiKey) {
    changed.apiKey = current.apiKey;
  }
  if (current.model !== undefined && current.model !== loaded.model) {
    changed.model = current.model;
  }
  return changed;
}

/**
 * A stored selection that is missing or unusable is still shown so the operator can diagnose
 * it. It is only submitted when the operator changes it, so unrelated saves keep it intact.
 */
export function resolveInitialSelection(config: CopilotConfigView): string {
  return config.selectedConnection ?? '';
}

export function changedSelection(loaded: string, current: string): string | undefined {
  return current === loaded ? undefined : current;
}

export function buildCopilotConfigPayload({
  selectedConnection,
  apiKey,
  model,
}: CopilotConfigPayloadInput): CopilotConfigPayload {
  const payload: CopilotConfigPayload = {};
  if (selectedConnection !== undefined) {
    payload.selectedConnection = selectedConnection.trim();
  }
  // Stored legacy fields remain editable throughout deprecation, independently of routing.
  if (apiKey !== undefined) {
    payload.apiKey = apiKey;
  }
  if (model !== undefined) {
    payload.model = model;
  }
  return payload;
}
