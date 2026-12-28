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
  AgentEndpoint,
  AgentSummary,
  AgentMetadataUpdateData,
  AgentVersionStatus,
  NamingServiceRef,
} from '@/types/agent';
import type { PublishPipelineInfo } from '@/types/pipeline';
import { canForcePublish } from '@/components/ai/version-lifecycle';

export type AgentEditorMode = 'create' | 'metadata' | 'draft-create' | 'draft-edit';

export type DraftContentMode = 'direct' | 'copy';

export type ProtocolEditorKind = 'a2a' | 'ag-ui' | 'openai-chat-completions' | 'custom' | 'raw';

export type StructuredProtocolEditorKind = Exclude<ProtocolEditorKind, 'raw'>;

export type EndpointSourceMode =
  | 'declared-runtime'
  | 'runtime-declared';

export type DeclaredEndpointEditorValue = Pick<AgentEndpoint,
  'uri' | 'transport' | 'priority' | 'weight' | 'metadata'>;

interface ChatEditorFields {
  chatUrl: string;
  chatModel: string;
  chatStreaming?: boolean;
}

export interface StructuredProtocolEditorValues extends ChatEditorFields {
  originalCustomInterface?: AgentCallInterface;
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

export interface AgentEditorValues extends ChatEditorFields {
  originalCustomInterface?: AgentCallInterface;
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

function isIpv4Candidate(host: string): boolean {
  let dots = 0;
  for (let i = 0; i < host.length; i += 1) {
    const ch = host[i];
    if (ch === '.') {
      dots += 1;
    } else if (ch < '0' || ch > '9') {
      return false;
    }
  }
  return dots === 3;
}

function normalizeIpv4(host: string, originalUri: string): string {
  const octets = host.split('.');
  if (octets.length !== 4) {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  const normalized: number[] = [];
  for (const octet of octets) {
    if (!octet || octet.length > 3 || !/^[0-9]+$/.test(octet)) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
    const value = Number(octet);
    if (value > 255) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
    normalized.push(value);
  }
  return normalized.join('.');
}

function parseIpv6Section(section: string, originalUri: string): number[] {
  const words: number[] = [];
  if (!section) {
    return words;
  }
  const parts = section.split(':');
  for (let i = 0; i < parts.length; i += 1) {
    const part = parts[i];
    if (!part) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
    if (part.includes('.')) {
      if (i !== parts.length - 1) {
        throw new Error(`Invalid Endpoint URI: ${originalUri}`);
      }
      const octets = normalizeIpv4(part, originalUri).split('.').map(Number);
      words.push((octets[0] << 8) | octets[1]);
      words.push((octets[2] << 8) | octets[3]);
    } else {
      if (part.length > 4 || !/^[0-9a-fA-F]+$/.test(part)) {
        throw new Error(`Invalid Endpoint URI: ${originalUri}`);
      }
      words.push(parseInt(part, 16));
    }
  }
  return words;
}

function normalizeIpv6(host: string, originalUri: string): string {
  if (host.includes('%')) {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  const doubleColon = host.indexOf('::');
  if (doubleColon >= 0 && doubleColon !== host.lastIndexOf('::')) {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  let words: number[];
  if (doubleColon >= 0) {
    const leftRaw = host.slice(0, doubleColon);
    if (leftRaw.includes('.')) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
    const left = parseIpv6Section(leftRaw, originalUri);
    const right = parseIpv6Section(host.slice(doubleColon + 2), originalUri);
    const zeroCount = 8 - left.length - right.length;
    if (zeroCount < 1) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
    words = [...left, ...Array<number>(zeroCount).fill(0), ...right];
  } else {
    words = parseIpv6Section(host, originalUri);
    if (words.length !== 8) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
  }
  let bestStart = -1;
  let bestLength = 0;
  for (let i = 0; i < words.length;) {
    if (words[i] !== 0) {
      i += 1;
      continue;
    }
    let end = i;
    while (end < words.length && words[end] === 0) {
      end += 1;
    }
    const length = end - i;
    if (length >= 2 && length > bestLength) {
      bestStart = i;
      bestLength = length;
    }
    i = end;
  }
  const hexWords = words.map((word) => word.toString(16));
  if (bestStart < 0) {
    return hexWords.join(':');
  }
  const prefix = hexWords.slice(0, bestStart).join(':');
  const suffix = hexWords.slice(bestStart + bestLength).join(':');
  return `${prefix}::${suffix}`;
}

function validateStd3Hostname(asciiHost: string, originalUri: string): string {
  if (!asciiHost || asciiHost === '.') {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  const body = asciiHost.endsWith('.') ? asciiHost.slice(0, -1) : asciiHost;
  if (!body) {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  const labels = body.split('.');
  for (const label of labels) {
    if (!label || label.length > 63 || !/^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?$/i.test(label)) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
  }
  return asciiHost.toLowerCase();
}

function normalizeNonIpv6Host(host: string, originalUri: string): string {
  if (!host) {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  if (isIpv4Candidate(host)) {
    return normalizeIpv4(host, originalUri);
  }
  if (!/[^\x20-\x7e]/.test(host)) {
    return validateStd3Hostname(host, originalUri);
  }
  // Reject non-LDH ASCII characters before IDN conversion so underscores or invalid punctuation never slip through.
  for (const ch of host) {
    const code = ch.charCodeAt(0);
    if (code <= 0x7f && !/^[a-zA-Z0-9.-]$/.test(ch)) {
      throw new Error(`Invalid Endpoint URI: ${originalUri}`);
    }
  }
  let parsed: URL;
  try {
    parsed = new URL(`http://${host}`);
  } catch {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  if (!parsed.hostname) {
    throw new Error(`Invalid Endpoint URI: ${originalUri}`);
  }
  return validateStd3Hostname(parsed.hostname, originalUri);
}

function isAmbiguousNumericHost(rawHost: string): boolean {
  if (isIpv4Candidate(rawHost)) {
    return rawHost.split('.').some((octet) => octet.length > 1 && octet.startsWith('0'));
  }
  return /^[0-9]+(?:\.[0-9]+)*$/.test(rawHost) || /^0x[0-9a-f]+(?:\.|$)/i.test(rawHost);
}

function parseEndpointUri(uri: string): {
  canonicalUri: string;
  host: string;
  port: string;
  rawHost: string;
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
  const queryStart = rawSuffix.indexOf('?');
  const rawPath = queryStart >= 0 ? rawSuffix.slice(0, queryStart) : rawSuffix;
  if (!rawAuthority || rawAuthority.includes('@') || /%(?![0-9a-fA-F]{2})/.test(rawSuffix)
      || rawPath.includes('[') || rawPath.includes(']')) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }

  let rawHost: string;
  let ipv6 = false;
  let explicitPort: string | undefined;
  if (rawAuthority.startsWith('[')) {
    const closing = rawAuthority.indexOf(']');
    if (closing <= 1) {
      throw new Error(`Invalid Endpoint URI: ${uri}`);
    }
    ipv6 = true;
    rawHost = rawAuthority.slice(1, closing);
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
      rawHost = rawAuthority.slice(0, colon);
      const rawPort = rawAuthority.slice(colon + 1);
      if (!/^[0-9]+$/.test(rawPort)) {
        throw new Error(`Invalid Endpoint URI: ${uri}`);
      }
      explicitPort = rawPort;
    } else {
      rawHost = rawAuthority;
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

  const host = ipv6 ? normalizeIpv6(rawHost, uri) : normalizeNonIpv6Host(rawHost, uri);
  const formattedHost = ipv6 ? `[${host}]` : host;
  const canonicalUri = `${scheme}://${formattedHost}:${port}${rawSuffix}`;
  if ([...canonicalUri].length > MAX_ENDPOINT_URI_LENGTH) {
    throw new Error(`Invalid Endpoint URI: ${uri}`);
  }
  return { canonicalUri, host, port, rawHost, scheme };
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

export function validateChatUrl(value: string): string {
  const uri = required(value, 'Chat Completions URL');
  let scheme: string;
  try {
    scheme = parseEndpointUri(uri).scheme;
  } catch {
    // Never include a potentially credential-bearing address in the save error.
    throw new Error('Invalid Chat Completions URL');
  }
  if (scheme !== 'http' && scheme !== 'https') {
    throw new Error('Invalid Chat Completions URL');
  }
  const query = uri.indexOf('?');
  if (query >= 0) {
    for (const key of new URLSearchParams(uri.slice(query + 1)).keys()) {
      if (/^((x[-_]?)?api[-_]?key|access[-_]?token|token|authorization|password|client[-_]?secret|refresh[-_]?token)$/i.test(key)) {
        throw new Error('Remove credentials from the Chat Completions URL');
      }
    }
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
  if (protocol === 'openai-chat-completions') {
    return 'OpenAI-compatible Chat Completions';
  }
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
    originalCustomInterface: values.originalCustomInterface,
    agUiUrl: values.agUiUrl,
    chatUrl: values.chatUrl,
    chatModel: values.chatModel,
    chatStreaming: values.chatStreaming,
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
  const chat = editor.protocolEditorKind === 'openai-chat-completions';
  if (editor.protocolEditorKind === 'ag-ui' || chat) {
    const uri = chat ? validateChatUrl(editor.chatUrl) : validateAgUiRunUrl(editor.agUiUrl);
    const transport = chat ? 'HTTP' : 'HTTP+SSE';
    return {
      protocol: editor.protocolEditorKind,
      descriptorMediaType: 'application/json',
      nativeDescriptor: chat
        ? { url: uri, model: optionalString(editor.chatModel), streaming: editor.chatStreaming }
        : { url: uri },
      endpointSourceOrder: endpointSourceOrder(editor.endpointSourceMode),
      endpointSets: [{ source: 'DECLARED', endpoints: [{ uri, transport }] }],
    };
  }
  if (editor.originalCustomInterface) {
    // The editor cannot distinguish an absent DECLARED set from an explicitly empty one.
    const original = protocolEditorFields(editor.originalCustomInterface);
    if (editor.customProtocol === original.customProtocol
        && editor.customProtocolVersion === original.customProtocolVersion
        && editor.customDescriptorMediaType === original.customDescriptorMediaType
        && editor.customNativeDescriptor === original.customNativeDescriptor
        && editor.endpointSourceMode === original.endpointSourceMode
        && JSON.stringify(editor.declaredEndpoints) === JSON.stringify(original.declaredEndpoints)) {
      return editor.originalCustomInterface;
    }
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
    return [{ ...endpoint, uri, transport }];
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
    chatUrl: '',
    chatModel: '',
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
    chatUrl: '',
    chatModel: '',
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

function matchesPresetEndpoint(
  callInterface: AgentCallInterface,
  validDescriptorUrl: string,
  transport: string,
): boolean {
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
  if (!endpoint || endpoint.transport !== transport) {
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
    const parsedEndpoint = parseEndpointUri(endpoint.uri);
    const parsedDescriptor = parseEndpointUri(validDescriptorUrl);
    if (parsedEndpoint.rawHost !== parsedDescriptor.rawHost
        && (isAmbiguousNumericHost(parsedEndpoint.rawHost)
          || isAmbiguousNumericHost(parsedDescriptor.rawHost))) {
      return false;
    }
    return parsedEndpoint.canonicalUri === parsedDescriptor.canonicalUri;
  } catch {
    return false;
  }
}

type ProtocolEditorFields = Partial<StructuredProtocolEditorValues> & {
  protocolEditorKind: StructuredProtocolEditorKind;
};

function presetFields(callInterface: AgentCallInterface): ProtocolEditorFields | undefined {
  const { protocol, protocolVersion, descriptorMediaType, nativeDescriptor } = callInterface;
  const chat = protocol === 'openai-chat-completions';
  if ((protocol !== 'ag-ui' && !chat) || protocolVersion
      || descriptorMediaType !== 'application/json' || !isObject(nativeDescriptor)) {
    return;
  }
  const { url, model, streaming } = nativeDescriptor;
  if (typeof url !== 'string' || url !== url.trim()) {
    return;
  }
  const allowed = chat ? ['url', 'model', 'streaming'] : ['url'];
  if (Object.keys(nativeDescriptor).some((key) => !allowed.includes(key))
      || (model !== undefined && (typeof model !== 'string' || optionalString(model) !== model))
      || (streaming !== undefined && typeof streaming !== 'boolean')) {
    return;
  }
  try {
    if (chat) {
      validateChatUrl(url);
    } else {
      validateAgUiRunUrl(url);
    }
  } catch {
    return;
  }
  if (!matchesPresetEndpoint(callInterface, url, chat ? 'HTTP' : 'HTTP+SSE')) {
    return;
  }
  return chat
    ? { protocolEditorKind: protocol, chatUrl: url, chatModel: model ?? '', chatStreaming: streaming }
    : { protocolEditorKind: protocol, agUiUrl: url };
}

function protocolEditorFields(callInterface: AgentCallInterface): ProtocolEditorFields {
  const common = {
    endpointSourceMode: endpointSourceMode(callInterface.endpointSourceOrder),
    declaredEndpoints: declaredEndpointsOf(callInterface).map((endpoint) => {
      const { uri, transport, priority, weight, metadata } = endpoint;
      return {
        uri, transport,
        ...(priority !== undefined && priority !== 0 && { priority }),
        ...(weight !== undefined && weight !== 1 && { weight }),
        ...(metadata && Object.keys(metadata).length > 0 && { metadata }),
      };
    }),
  };
  if (callInterface.protocol.toLowerCase() === 'a2a') {
    return {
      ...common,
      protocolEditorKind: 'a2a',
      agentCard: JSON.stringify(callInterface.nativeDescriptor, null, 2),
    };
  }
  const preset = presetFields(callInterface);
  if (preset) {
    return { ...common, ...preset };
  }
  return {
    ...common,
    protocolEditorKind: 'custom',
    originalCustomInterface: callInterface,
    customProtocol: callInterface.protocol,
    customProtocolVersion: callInterface.protocolVersion || '',
    customDescriptorMediaType: callInterface.descriptorMediaType || '',
    customNativeDescriptor: JSON.stringify(callInterface.nativeDescriptor, null, 2),
  };
}

export function callInterfacesToProtocolEditors(
  callInterfaces: AgentCallInterface[],
): StructuredProtocolEditorValues[] {
  return callInterfaces.map((callInterface) => {
    const fields = protocolEditorFields(callInterface);
    return { ...createStructuredProtocolEditor(fields.protocolEditorKind), ...fields };
  });
}

export function callInterfacesToEditorValues(
  callInterfaces: AgentCallInterface[],
): Partial<AgentEditorValues> {
  return {
    ...(callInterfaces.length === 1
      ? protocolEditorFields(callInterfaces[0])
      : { protocolEditorKind: 'raw' as const }),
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
