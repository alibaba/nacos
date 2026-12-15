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

import type {
  AgentCallInterface,
  AgentDraftCreateData,
  AgentDraftUpdateData,
  AgentSummary,
  AgentMetadataUpdateData,
  AgentVersionStatus,
  NamingServiceRef,
} from '@/types/agent';
import type { PublishPipelineInfo } from '@/types/pipeline';
import { canForcePublish } from '@/components/ai/version-lifecycle';

export type AgentEditorMode = 'create' | 'metadata' | 'draft-create' | 'draft-edit';

export type DraftContentMode = 'direct' | 'copy';

export type ProtocolEditorKind = 'a2a' | 'ag-ui' | 'custom' | 'raw';

export type StructuredProtocolEditorKind = Exclude<ProtocolEditorKind, 'raw'>;

export type EndpointSourceMode =
  | 'declared-runtime'
  | 'runtime-declared';

export interface DeclaredEndpointEditorValue {
  uri: string;
  transport: string;
}

export interface StructuredProtocolEditorValues {
  protocolEditorKind: StructuredProtocolEditorKind;
  agUiUrl: string;
  agentCard: string;
  customProtocol: string;
  customProtocolVersion: string;
  customDescriptorMediaType: string;
  customNativeDescriptor: string;
  endpointSourceMode: EndpointSourceMode;
  declaredEndpoints: DeclaredEndpointEditorValue[];
}

export interface A2aImportProjection {
  agentName: string;
  version: string;
  displayName: string;
  description: string;
  providerName: string;
  providerUrl: string;
  tags: string;
  protocolEditor: StructuredProtocolEditorValues;
}

export type AgentVersionAction =
  | 'submit'
  | 'publish'
  | 'forcePublish'
  | 'redraft'
  | 'online'
  | 'offline'
  | 'editDraft'
  | 'deleteDraft';

export interface AgentEditorValues {
  agentName: string;
  version: string;
  displayName: string;
  description: string;
  iconUrl: string;
  providerName: string;
  providerUrl: string;
  tags: string;
  extensions: string;
  status: 'enable' | 'disable';
  protocolEditorKind: ProtocolEditorKind;
  agUiUrl: string;
  agentCard: string;
  customProtocol: string;
  customProtocolVersion: string;
  customDescriptorMediaType: string;
  customNativeDescriptor: string;
  endpointSourceMode: EndpointSourceMode;
  declaredEndpoints: DeclaredEndpointEditorValue[];
  callInterfaces: string;
  basedOnVersion: string;
  author: string;
  changeDescription: string;
}

function required(value: string, name: string): string {
  const result = value.trim();
  if (!result) {
    throw new Error(`${name} is required`);
  }
  return result;
}

function parseJson(value: string, name: string): unknown {
  try {
    return JSON.parse(value);
  } catch {
    throw new Error(`${name} must be valid JSON`);
  }
}

function parseAgentCardJson(value: string): unknown {
  const withoutTrailingCommas = value.replace(
    /("(?:\\.|[^"\\])*")|,\s*([}\]])/g,
    (match, quoted, closing) => quoted || closing || match,
  );
  return parseJson(withoutTrailingCommas, 'agentCard');
}

function isObject(value: unknown): value is Record<string, unknown> {
  return value !== null && !Array.isArray(value) && typeof value === 'object';
}

function optionalString(value: unknown): string | undefined {
  return typeof value === 'string' && value.trim() ? value.trim() : undefined;
}

function validateTransport(value: string): string {
  const transport = required(value, 'transport');
  if (!/^[0-9A-Za-z+-]{1,64}$/.test(transport)) {
    throw new Error('transport must contain 1 to 64 letters, digits, +, or -');
  }
  return transport;
}

const MAX_ENDPOINT_URI_LENGTH = 2048;

function parseEndpointUri(uri: string): {
  canonicalUri: string;
  host: string;
  port: string;
  scheme: string;
} {
  if (!uri || [...uri].length > MAX_ENDPOINT_URI_LENGTH) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  const hasControlOrWhitespace = [...uri].some((ch) => {
    const code = ch.charCodeAt(0);
    return code <= 0x20 || (code >= 0x7f && code <= 0x9f);
  });
  if (hasControlOrWhitespace || /["<>\\^`{|}]/.test(uri) || uri.includes('#')) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  const match = /^([a-zA-Z][a-zA-Z0-9+.-]*):\/\/([^/?#]*)([^#]*)$/.exec(uri);
  if (!match) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  const scheme = match[1].toLowerCase();
  const rawAuthority = match[2];
  const rawSuffix = match[3];
  if (!rawAuthority || rawAuthority.includes('@') || /%(?![0-9a-fA-F]{2})/.test(rawSuffix)) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }

  let explicitPort: string | undefined;
  if (rawAuthority.startsWith('[')) {
    const closing = rawAuthority.indexOf(']');
    if (closing <= 1) {
      throw new Error(`Invalid Endpoint URI: ${uri}`);
    }
    const suffix = rawAuthority.slice(closing + 1);
    if (suffix) {
      if (!/^:[0-9]+$/.test(suffix)) {
        throw new Error(`Invalid Endpoint URI: ${uri}`);
      }
      explicitPort = suffix.slice(1);
    }
  } else {
    const colon = rawAuthority.indexOf(':');
    if (colon >= 0) {
      if (colon === 0 || colon !== rawAuthority.lastIndexOf(':') || colon === rawAuthority.length - 1) {
        throw new Error(`Invalid Endpoint URI: ${uri}`);
      }
      const rawPort = rawAuthority.slice(colon + 1);
      if (!/^[0-9]+$/.test(rawPort)) {
        throw new Error(`Invalid Endpoint URI: ${uri}`);
      }
      explicitPort = rawPort;
    }
  }

  let port: string;
  if (explicitPort !== undefined) {
    const portNumber = Number(explicitPort);
    if (!Number.isInteger(portNumber) || portNumber < 1 || portNumber > 65535) {
      throw new Error(`Invalid Endpoint URI: ${uri}`);
    }
    port = String(portNumber);
  } else if (scheme === 'http' || scheme === 'ws') {
    port = '80';
  } else if (scheme === 'https' || scheme === 'wss') {
    port = '443';
  } else {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }

  let parsed: URL;
  try {
    parsed = new URL(uri);
  } catch {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  if (!parsed.hostname || parsed.username || parsed.password || parsed.hash) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  const host = parsed.hostname.toLowerCase();
  const canonicalUri = `${scheme}://${host}:${port}${rawSuffix}`;
  if ([...canonicalUri].length > MAX_ENDPOINT_URI_LENGTH) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  return { canonicalUri, host, port, scheme };
}

function endpointKey(uri: string, transport: string): string {
  const { host, port } = parseEndpointUri(uri);
  return `${host}@@${port}@@${transport}`;
}

export function validateAgUiRunUrl(value: string): string {
  const uri = required(value, 'AG-UI run URL');
  const { scheme } = parseEndpointUri(uri);
  if (scheme !== 'http' && scheme !== 'https') {
    throw new Error(`Invalid AG-UI run URL: ${uri}`);
  }
  return uri;
}

function endpointSourceOrder(mode: EndpointSourceMode): AgentCallInterface['endpointSourceOrder'] {
  switch (mode) {
    case 'declared-runtime':
      return ['DECLARED', 'RUNTIME'];
    case 'runtime-declared':
      return ['RUNTIME', 'DECLARED'];
  }
}

function endpointSourceMode(
  order: AgentCallInterface['endpointSourceOrder'],
): EndpointSourceMode {
  const key = Array.isArray(order) ? order.join(',') : '';
  switch (key) {
    case 'RUNTIME,DECLARED':
      return 'runtime-declared';
    case 'DECLARED,RUNTIME':
      return 'declared-runtime';
    default:
      throw new Error('endpointSourceOrder must contain both DECLARED and RUNTIME');
  }
}

export type EndpointSourceLabelKey =
  | 'agent.endpointSourceDeclaredFirst'
  | 'agent.endpointSourceRuntimeFirst';

export function endpointSourceModeLabelKey(mode: EndpointSourceMode): EndpointSourceLabelKey {
  switch (mode) {
    case 'declared-runtime':
      return 'agent.endpointSourceDeclaredFirst';
    case 'runtime-declared':
      return 'agent.endpointSourceRuntimeFirst';
  }
}

export function endpointSourceOrderLabelKey(
  order: AgentCallInterface['endpointSourceOrder'],
): EndpointSourceLabelKey | null {
  const key = Array.isArray(order) ? order.join(',') : '';
  if (key !== 'DECLARED,RUNTIME' && key !== 'RUNTIME,DECLARED') {
    return null;
  }
  return endpointSourceModeLabelKey(endpointSourceMode(order));
}

export function formatProtocolLabel(protocol: string): string {
  const normalized = protocol.toLowerCase();
  if (normalized === 'a2a') {
    return 'A2A';
  }
  return normalized === 'ag-ui' ? 'AG-UI' : protocol;
}

function normalizeA2aInterface(
  value: unknown,
  fallbackTransport?: string,
  fallbackVersion?: string,
): Record<string, unknown> {
  if (!isObject(value)) {
    throw new Error('AgentCard interface must be a JSON object');
  }
  const url = required(optionalString(value.url) || '', 'AgentCard interface url');
  endpointKey(url, optionalString(value.protocolBinding)
    || optionalString(value.transport)
    || fallbackTransport
    || '');
  const protocolBinding = validateTransport(
    optionalString(value.protocolBinding)
      || optionalString(value.transport)
      || fallbackTransport
      || '',
  );
  const protocolVersion = required(
    optionalString(value.protocolVersion) || fallbackVersion || '',
    'AgentCard interface protocolVersion',
  );
  return {
    ...value,
    url,
    transport: protocolBinding,
    protocolBinding,
    protocolVersion,
  };
}

function normalizeA2aAgentCard(
  agentName: string,
  version: string,
  text: string,
): { card: Record<string, unknown>; declaredEndpoints: NonNullable<AgentCallInterface['endpointSets']>[number]['endpoints'] } {
  const parsed = parseAgentCardJson(required(text, 'agentCard'));
  if (!isObject(parsed)) {
    throw new Error('agentCard must be a JSON object');
  }
  const card: Record<string, unknown> = { ...parsed, name: agentName, version };
  const topProtocolVersion = optionalString(card.protocolVersion);
  const preferredTransport = optionalString(card.preferredTransport);
  let interfaces: Record<string, unknown>[];
  if (Array.isArray(card.supportedInterfaces) && card.supportedInterfaces.length > 0) {
    interfaces = card.supportedInterfaces.map((item) => normalizeA2aInterface(
      item,
      preferredTransport,
      topProtocolVersion,
    ));
  } else {
    const preferred = normalizeA2aInterface({
      url: card.url,
      protocolBinding: preferredTransport,
      protocolVersion: topProtocolVersion,
    });
    interfaces = [preferred];
    if (Array.isArray(card.additionalInterfaces)) {
      interfaces.push(...card.additionalInterfaces.map((item) => normalizeA2aInterface(
        item,
        optionalString(preferred.protocolBinding),
        optionalString(preferred.protocolVersion),
      )));
    }
  }
  const preferred = interfaces[0];
  card.supportedInterfaces = interfaces;
  card.url = preferred.url;
  card.preferredTransport = preferred.protocolBinding;
  card.protocolVersion = preferred.protocolVersion;
  card.additionalInterfaces = interfaces.slice(1);
  card.description ??= '';
  card.capabilities ??= {};
  card.defaultInputModes ??= [];
  card.defaultOutputModes ??= [];
  card.skills ??= [];

  const seen = new Set<string>();
  const declaredEndpoints = interfaces.flatMap((item) => {
    const uri = String(item.url);
    const transport = String(item.protocolBinding);
    const key = endpointKey(uri, transport);
    if (seen.has(key)) {
      return [];
    }
    seen.add(key);
    return [{ uri, transport }];
  });
  return { card, declaredEndpoints };
}

export function a2aDeclaredEndpointsFromAgentCard(
  text: string,
): DeclaredEndpointEditorValue[] {
  const parsed = parseAgentCardJson(required(text, 'agentCard'));
  if (!isObject(parsed)) {
    throw new Error('agentCard must be a JSON object');
  }
  let interfaces: unknown[] = [];
  if (Array.isArray(parsed.supportedInterfaces) && parsed.supportedInterfaces.length > 0) {
    interfaces = parsed.supportedInterfaces;
  } else if (parsed.url) {
    interfaces = [{
      url: parsed.url,
      protocolBinding: parsed.preferredTransport,
      transport: parsed.preferredTransport,
    }];
    if (Array.isArray(parsed.additionalInterfaces)) {
      interfaces.push(...parsed.additionalInterfaces);
    }
  }
  return interfaces.flatMap((item) => {
    if (!isObject(item)) {
      return [];
    }
    const uri = optionalString(item.url) || '';
    const transport = optionalString(item.protocolBinding) || optionalString(item.transport) || '';
    return uri || transport ? [{ uri, transport }] : [];
  });
}

export function updateA2aAgentCardEndpoints(
  text: string,
  endpoints: DeclaredEndpointEditorValue[],
): string {
  const parsed = parseAgentCardJson(required(text, 'agentCard'));
  if (!isObject(parsed)) {
    throw new Error('agentCard must be a JSON object');
  }
  const existingInterfaces = Array.isArray(parsed.supportedInterfaces)
    ? parsed.supportedInterfaces
    : [];
  const fallbackVersion = optionalString(parsed.protocolVersion);
  const interfaces = endpoints.map((endpoint, index) => {
    const existing = isObject(existingInterfaces[index]) ? existingInterfaces[index] : {};
    const protocolVersion = optionalString(existing.protocolVersion) || fallbackVersion;
    return {
      ...existing,
      url: endpoint.uri,
      protocolBinding: endpoint.transport,
      transport: endpoint.transport,
      ...(protocolVersion ? { protocolVersion } : {}),
    };
  });
  const card: Record<string, unknown> = {
    ...parsed,
    supportedInterfaces: interfaces,
    additionalInterfaces: interfaces.slice(1),
  };
  if (interfaces.length > 0) {
    card.url = interfaces[0].url;
    card.preferredTransport = interfaces[0].protocolBinding;
    if (interfaces[0].protocolVersion) {
      card.protocolVersion = interfaces[0].protocolVersion;
    }
  } else {
    delete card.url;
    delete card.preferredTransport;
    card.additionalInterfaces = [];
  }
  return JSON.stringify(card, null, 2);
}

function editorFromValues(values: AgentEditorValues): StructuredProtocolEditorValues {
  if (values.protocolEditorKind === 'raw') {
    throw new Error('raw callInterfaces cannot be converted to a structured protocol');
  }
  return {
    protocolEditorKind: values.protocolEditorKind,
    agUiUrl: values.agUiUrl,
    agentCard: values.agentCard,
    customProtocol: values.customProtocol,
    customProtocolVersion: values.customProtocolVersion,
    customDescriptorMediaType: values.customDescriptorMediaType,
    customNativeDescriptor: values.customNativeDescriptor,
    endpointSourceMode: values.endpointSourceMode,
    declaredEndpoints: values.declaredEndpoints,
  };
}

function buildStructuredCallInterface(
  agentName: string,
  version: string,
  editor: StructuredProtocolEditorValues,
): AgentCallInterface {
  if (editor.protocolEditorKind === 'a2a') {
    const normalized = normalizeA2aAgentCard(agentName, version, editor.agentCard);
    return {
      protocol: 'a2a',
      protocolVersion: String(normalized.card.protocolVersion),
      descriptorMediaType: 'application/json',
      nativeDescriptor: normalized.card,
      endpointSourceOrder: endpointSourceOrder(editor.endpointSourceMode),
      endpointSets: [{ source: 'DECLARED', endpoints: normalized.declaredEndpoints }],
    };
  }
  if (editor.protocolEditorKind === 'ag-ui') {
    const uri = validateAgUiRunUrl(editor.agUiUrl);
    return {
      protocol: 'ag-ui',
      descriptorMediaType: 'application/json',
      nativeDescriptor: { url: uri },
      endpointSourceOrder: endpointSourceOrder(editor.endpointSourceMode),
      endpointSets: [{ source: 'DECLARED', endpoints: [{ uri, transport: 'HTTP+SSE' }] }],
    };
  }
  const nativeDescriptor = parseJson(
    required(editor.customNativeDescriptor, 'nativeDescriptor'),
    'nativeDescriptor',
  );
  if (nativeDescriptor === null) {
    throw new Error('nativeDescriptor must not be JSON null');
  }
  const seen = new Set<string>();
  const declaredEndpoints = editor.declaredEndpoints.flatMap((endpoint) => {
    if (!endpoint.uri.trim() && !endpoint.transport.trim()) {
      return [];
    }
    const uri = required(endpoint.uri, 'Endpoint uri');
    const transport = validateTransport(endpoint.transport);
    const key = endpointKey(uri, transport);
    if (seen.has(key)) {
      return [];
    }
    seen.add(key);
    return [{ uri, transport }];
  });
  return {
    protocol: required(editor.customProtocol, 'protocol'),
    protocolVersion: editor.customProtocolVersion.trim() || undefined,
    descriptorMediaType: required(editor.customDescriptorMediaType, 'descriptorMediaType'),
    nativeDescriptor,
    endpointSourceOrder: endpointSourceOrder(editor.endpointSourceMode),
    endpointSets: declaredEndpoints.length > 0
      ? [{ source: 'DECLARED', endpoints: declaredEndpoints }] : undefined,
  };
}

function validateUniqueProtocols(callInterfaces: AgentCallInterface[]): AgentCallInterface[] {
  const protocols = new Set<string>();
  for (const callInterface of callInterfaces) {
    if (protocols.has(callInterface.protocol)) {
      throw new Error(`protocol must be unique: ${callInterface.protocol}`);
    }
    protocols.add(callInterface.protocol);
  }
  return callInterfaces;
}

function serializeOptionalObject(value: string, name: string): string | undefined {
  if (!value.trim()) {
    return undefined;
  }
  const parsed = parseJson(value, name);
  if (parsed === null || Array.isArray(parsed) || typeof parsed !== 'object') {
    throw new Error(`${name} must be a JSON object`);
  }
  return JSON.stringify(parsed);
}

function serializeCallInterfaces(
  values: AgentEditorValues,
  protocolEditors?: StructuredProtocolEditorValues[],
): string {
  const agentName = required(values.agentName, 'agentName');
  const version = required(values.version, 'version');
  if (protocolEditors) {
    if (protocolEditors.length === 0) {
      throw new Error('at least one protocol is required');
    }
    return JSON.stringify(validateUniqueProtocols(protocolEditors.map(
      (editor) => buildStructuredCallInterface(agentName, version, editor),
    )));
  }
  if (values.protocolEditorKind !== 'raw') {
    return JSON.stringify([buildStructuredCallInterface(
      agentName,
      version,
      editorFromValues(values),
    )]);
  }
  const parsed = parseJson(
    required(values.callInterfaces, 'callInterfaces'),
    'callInterfaces',
  );
  if (!Array.isArray(parsed) || parsed.length === 0) {
    throw new Error('callInterfaces must be a non-empty JSON array');
  }
  for (const callInterface of parsed) {
    if (!isObject(callInterface)) {
      throw new Error('callInterface must be a JSON object');
    }
    endpointSourceMode(callInterface.endpointSourceOrder as AgentCallInterface['endpointSourceOrder']);
  }
  return JSON.stringify(parsed);
}

function serializeProvider(values: AgentEditorValues): string | undefined {
  const name = values.providerName.trim();
  const url = values.providerUrl.trim();
  if (!name && !url) {
    return undefined;
  }
  if (!name) {
    throw new Error('providerName is required when providerUrl is set');
  }
  return JSON.stringify(url ? { name, url } : { name });
}

function serializeTags(value: string): string | undefined {
  const tags = value.split(',').map((item) => item.trim()).filter(Boolean);
  return tags.length > 0 ? JSON.stringify(tags) : undefined;
}

export function buildDraftCreateData(
  namespaceId: string,
  values: AgentEditorValues,
  initial: boolean,
  contentMode: DraftContentMode,
  protocolEditors?: StructuredProtocolEditorValues[],
): AgentDraftCreateData {
  const result: AgentDraftCreateData = {
    namespaceId,
    agentName: required(values.agentName, 'agentName'),
    version: required(values.version, 'version'),
    author: values.author.trim() || undefined,
    changeDescription: values.changeDescription.trim() || undefined,
  };
  if (contentMode === 'direct') {
    result.callInterfaces = serializeCallInterfaces(values, protocolEditors);
  } else {
    result.basedOnVersion = required(values.basedOnVersion, 'basedOnVersion');
  }
  if (initial) {
    result.displayName = values.displayName.trim() || undefined;
    result.description = values.description.trim() || undefined;
    result.iconUrl = values.iconUrl.trim() || undefined;
    result.provider = serializeProvider(values);
    result.tags = serializeTags(values.tags);
    result.extensions = serializeOptionalObject(values.extensions, 'extensions');
  }
  return result;
}

export function createStructuredProtocolEditor(
  kind: StructuredProtocolEditorKind = 'a2a',
  agentCard = '{}',
): StructuredProtocolEditorValues {
  let declaredEndpoints: DeclaredEndpointEditorValue[] = [{
    uri: '',
    transport: kind === 'ag-ui' ? 'HTTP+SSE' : 'HTTP',
  }];
  if (kind === 'a2a') {
    try {
      declaredEndpoints = a2aDeclaredEndpointsFromAgentCard(agentCard);
    } catch {
      declaredEndpoints = [];
    }
  }
  return {
    protocolEditorKind: kind,
    agUiUrl: '',
    agentCard,
    customProtocol: '',
    customProtocolVersion: '',
    customDescriptorMediaType: 'application/json',
    customNativeDescriptor: '{}',
    endpointSourceMode: 'declared-runtime',
    declaredEndpoints,
  };
}

export function projectA2aAgentCard(
  text: string,
  fallbackVersion = '',
): A2aImportProjection {
  const parsed = parseAgentCardJson(required(text, 'agentCard'));
  if (!isObject(parsed)) {
    throw new Error('agentCard must be a JSON object');
  }
  const agentName = required(optionalString(parsed.name) || '', 'AgentCard name');
  const version = required(
    optionalString(parsed.version) || fallbackVersion,
    'AgentCard version',
  );
  const normalized = normalizeA2aAgentCard(agentName, version, text);
  const provider: Record<string, unknown> = isObject(parsed.provider) ? parsed.provider : {};
  const providerName = optionalString(provider.organization)
    || optionalString(provider.name)
    || '';
  const providerUrl = optionalString(provider.url) || '';
  const tags = new Set<string>();
  if (Array.isArray(parsed.skills)) {
    for (const skill of parsed.skills) {
      if (isObject(skill) && Array.isArray(skill.tags)) {
        for (const tag of skill.tags) {
          if (typeof tag === 'string' && tag.trim()) {
            tags.add(tag.trim());
          }
        }
      }
    }
  }
  return {
    agentName,
    version,
    displayName: agentName,
    description: optionalString(parsed.description) || '',
    providerName,
    providerUrl,
    tags: [...tags].join(', '),
    protocolEditor: createStructuredProtocolEditor(
      'a2a',
      JSON.stringify(normalized.card, null, 2),
    ),
  };
}

export function buildDraftUpdateData(
  namespaceId: string,
  values: AgentEditorValues,
  protocolEditors?: StructuredProtocolEditorValues[],
): AgentDraftUpdateData {
  return {
    namespaceId,
    agentName: required(values.agentName, 'agentName'),
    version: required(values.version, 'version'),
    callInterfaces: serializeCallInterfaces(values, protocolEditors),
    changeDescription: values.changeDescription.trim() || undefined,
  };
}

export function buildMetadataUpdateData(
  namespaceId: string,
  values: AgentEditorValues,
): AgentMetadataUpdateData {
  return {
    namespaceId,
    agentName: required(values.agentName, 'agentName'),
    displayName: values.displayName.trim() || undefined,
    description: values.description.trim() || undefined,
    iconUrl: values.iconUrl.trim() || undefined,
    provider: serializeProvider(values),
    tags: serializeTags(values.tags),
    extensions: serializeOptionalObject(values.extensions, 'extensions'),
    status: values.status,
  };
}

export function buildAgentStatusUpdateData(
  namespaceId: string,
  agent: AgentSummary,
  enabled: boolean,
): AgentMetadataUpdateData {
  return buildMetadataUpdateData(namespaceId, metadataToEditorValues({
    ...agent,
    status: enabled ? 'enable' : 'disable',
  }));
}

export function metadataToEditorValues(agent: AgentSummary): AgentEditorValues {
  return {
    agentName: agent.agentName,
    version: '',
    displayName: agent.displayName || '',
    description: agent.description || '',
    iconUrl: agent.iconUrl || '',
    providerName: agent.provider?.name || '',
    providerUrl: agent.provider?.url || '',
    tags: agent.tags?.join(', ') || '',
    extensions: agent.extensions ? JSON.stringify(agent.extensions, null, 2) : '',
    status: agent.status,
    protocolEditorKind: 'a2a',
    agUiUrl: '',
    agentCard: '',
    customProtocol: '',
    customProtocolVersion: '',
    customDescriptorMediaType: 'application/json',
    customNativeDescriptor: '{}',
    endpointSourceMode: 'declared-runtime',
    declaredEndpoints: [],
    callInterfaces: '',
    basedOnVersion: '',
    author: '',
    changeDescription: '',
  };
}

export function callInterfacesToText(callInterfaces: AgentCallInterface[]): string {
  return JSON.stringify(callInterfaces, null, 2);
}

function canRoundTripAgUiPreset(callInterface: AgentCallInterface): boolean {
  if (callInterface.protocol !== 'ag-ui') {
    return false;
  }
  if (callInterface.protocolVersion) {
    return false;
  }
  if (callInterface.descriptorMediaType !== 'application/json') {
    return false;
  }
  if (!isObject(callInterface.nativeDescriptor)) {
    return false;
  }
  const descriptorKeys = Object.keys(callInterface.nativeDescriptor);
  if (descriptorKeys.length !== 1 || descriptorKeys[0] !== 'url') {
    return false;
  }
  const descriptorUrl = callInterface.nativeDescriptor.url;
  if (typeof descriptorUrl !== 'string') {
    return false;
  }
  let validDescriptorUrl: string;
  try {
    validDescriptorUrl = validateAgUiRunUrl(descriptorUrl);
    endpointSourceMode(callInterface.endpointSourceOrder);
  } catch {
    return false;
  }
  if (validDescriptorUrl !== descriptorUrl) {
    return false;
  }
  const endpointSets = callInterface.endpointSets;
  if (!Array.isArray(endpointSets) || endpointSets.length !== 1) {
    return false;
  }
  const declaredSet = endpointSets[0];
  if (!declaredSet || declaredSet.source !== 'DECLARED' || !Array.isArray(declaredSet.endpoints)
      || declaredSet.endpoints.length !== 1) {
    return false;
  }
  const endpoint = declaredSet.endpoints[0];
  if (!endpoint || endpoint.transport !== 'HTTP+SSE') {
    return false;
  }
  if (endpoint.priority !== undefined && endpoint.priority !== 0) {
    return false;
  }
  if (endpoint.weight !== undefined && endpoint.weight !== 1) {
    return false;
  }
  if (endpoint.healthy !== undefined && endpoint.healthy !== true) {
    return false;
  }
  if (endpoint.enabled !== undefined && endpoint.enabled !== true) {
    return false;
  }
  if (endpoint.metadata && Object.keys(endpoint.metadata).length > 0) {
    return false;
  }
  if (endpoint.bindings && endpoint.bindings.length > 0) {
    return false;
  }
  if (endpoint.uri === validDescriptorUrl) {
    return true;
  }
  try {
    return parseEndpointUri(endpoint.uri).canonicalUri
      === parseEndpointUri(validDescriptorUrl).canonicalUri;
  } catch {
    return false;
  }
}

function agUiUrlOf(callInterface: AgentCallInterface): string {
  if (isObject(callInterface.nativeDescriptor)
      && typeof callInterface.nativeDescriptor.url === 'string') {
    return callInterface.nativeDescriptor.url;
  }
  return declaredEndpointsOf(callInterface)[0]?.uri || '';
}

export function callInterfacesToProtocolEditors(
  callInterfaces: AgentCallInterface[],
): StructuredProtocolEditorValues[] {
  return callInterfaces.map((callInterface) => {
    const common = {
      endpointSourceMode: endpointSourceMode(callInterface.endpointSourceOrder),
      declaredEndpoints: declaredEndpointsOf(callInterface).map((endpoint) => ({
        uri: endpoint.uri,
        transport: endpoint.transport,
      })),
    };
    if (callInterface.protocol.toLowerCase() === 'a2a') {
      return {
        ...createStructuredProtocolEditor('a2a'),
        ...common,
        agentCard: JSON.stringify(callInterface.nativeDescriptor, null, 2),
      };
    }
    if (canRoundTripAgUiPreset(callInterface)) {
      return {
        ...createStructuredProtocolEditor('ag-ui'),
        ...common,
        agUiUrl: agUiUrlOf(callInterface),
      };
    }
    return {
      ...createStructuredProtocolEditor('custom'),
      ...common,
      customProtocol: callInterface.protocol,
      customProtocolVersion: callInterface.protocolVersion || '',
      customDescriptorMediaType: callInterface.descriptorMediaType || '',
      customNativeDescriptor: JSON.stringify(callInterface.nativeDescriptor, null, 2),
    };
  });
}

export function callInterfacesToEditorValues(
  callInterfaces: AgentCallInterface[],
): Partial<AgentEditorValues> {
  if (callInterfaces.length !== 1) {
    return {
      protocolEditorKind: 'raw',
      callInterfaces: callInterfacesToText(callInterfaces),
    };
  }
  const callInterface = callInterfaces[0];
  if (callInterface.protocol.toLowerCase() === 'a2a') {
    return {
      protocolEditorKind: 'a2a',
      agentCard: JSON.stringify(callInterface.nativeDescriptor, null, 2),
      endpointSourceMode: endpointSourceMode(callInterface.endpointSourceOrder),
      declaredEndpoints: declaredEndpointsOf(callInterface).map((endpoint) => ({
        uri: endpoint.uri,
        transport: endpoint.transport,
      })),
      callInterfaces: callInterfacesToText(callInterfaces),
    };
  }
  if (canRoundTripAgUiPreset(callInterface)) {
    return {
      protocolEditorKind: 'ag-ui',
      agUiUrl: agUiUrlOf(callInterface),
      endpointSourceMode: endpointSourceMode(callInterface.endpointSourceOrder),
      declaredEndpoints: declaredEndpointsOf(callInterface).map((endpoint) => ({
        uri: endpoint.uri,
        transport: endpoint.transport,
      })),
      callInterfaces: callInterfacesToText(callInterfaces),
    };
  }
  return {
    protocolEditorKind: 'custom',
    customProtocol: callInterface.protocol,
    customProtocolVersion: callInterface.protocolVersion || '',
    customDescriptorMediaType: callInterface.descriptorMediaType || '',
    customNativeDescriptor: JSON.stringify(callInterface.nativeDescriptor, null, 2),
    endpointSourceMode: endpointSourceMode(callInterface.endpointSourceOrder),
    declaredEndpoints: declaredEndpointsOf(callInterface).map((endpoint) => ({
      uri: endpoint.uri,
      transport: endpoint.transport,
    })),
    callInterfaces: callInterfacesToText(callInterfaces),
  };
}

export function getVersionActions(
  status: AgentVersionStatus,
  pipelineInfo: PublishPipelineInfo | null = null,
  globalAdmin = false,
): AgentVersionAction[] {
  const showForcePublish = status !== 'draft'
    && canForcePublish(status, pipelineInfo, globalAdmin);
  switch (status) {
    case 'draft':
      return ['editDraft', 'submit', 'deleteDraft'];
    case 'reviewing':
      return showForcePublish ? ['forcePublish'] : [];
    case 'reviewed':
      return showForcePublish
        ? ['publish', 'forcePublish', 'redraft']
        : ['publish', 'redraft'];
    case 'online':
      return ['offline'];
    case 'offline':
      return ['online'];
  }
}

export function getProtocols(callInterfaces: AgentCallInterface[]): string[] {
  return [...new Set(callInterfaces.map((item) => item.protocol))];
}

export function runtimeCacheKey(version: string, protocol: string): string {
  return `${version}@@${protocol}`;
}

export function namingDetailPath(ref: NamingServiceRef): string {
  const params = new URLSearchParams({
    serviceName: ref.serviceName,
    groupName: ref.groupName,
    namespace: ref.namespaceId,
  });
  return `/serviceDetail?${params.toString()}`;
}

export function declaredEndpointsOf(callInterface?: AgentCallInterface) {
  return callInterface?.endpointSets?.find((set) => set.source === 'DECLARED')?.endpoints || [];
}

/** Endpoint state is derived from the two effective server flags. */
export function runtimeEndpointStatus(endpoint: { enabled?: boolean; healthy?: boolean }): string {
  if (endpoint.enabled === false) {
    return 'DISABLED';
  }
  return endpoint.healthy === false ? 'UNHEALTHY' : 'AVAILABLE';
}
