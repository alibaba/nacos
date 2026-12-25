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
import type { AgentCallInterface } from '@/types/agent';
import type { AgentEditorValues, EndpointSourceMode } from '../agent-console-model';
import {
  a2aDeclaredEndpointsFromAgentCard,
  buildDraftCreateData,
  buildDraftUpdateData,
  buildAgentStatusUpdateData,
  buildMetadataUpdateData,
  callInterfacesToEditorValues,
  callInterfacesToProtocolEditors,
  callInterfacesToText,
  createStructuredProtocolEditor,
  endpointSourceModeLabelKey,
  endpointSourceOrderLabelKey,
  formatProtocolLabel,
  getProtocols,
  getVersionActions,
  metadataToEditorValues,
  namingDetailPath,
  projectA2aAgentCard,
  runtimeCacheKey,
  runtimeEndpointStatus,
  updateA2aAgentCardEndpoints,
  validateAgUiRunUrl,
  validateChatUrl,
} from '../agent-console-model';

const CALL_INTERFACES: AgentCallInterface[] = [
  {
    protocol: 'custom',
    protocolVersion: '1.0.0',
    descriptorMediaType: 'application/json',
    nativeDescriptor: { name: 'demo' },
    endpointSourceOrder: ['RUNTIME', 'DECLARED'],
    endpointSets: [{ source: 'DECLARED', endpoints: [] }],
  },
];

function values(overrides: Partial<AgentEditorValues> = {}): AgentEditorValues {
  return {
    agentName: ' demo-agent ',
    version: ' 1.0.0 ',
    displayName: ' Demo ',
    description: ' Description ',
    iconUrl: ' https://example.com/icon.png ',
    providerName: ' Provider ',
    providerUrl: ' https://example.com ',
    tags: 'alpha, beta, alpha, ',
    extensions: '{"region":"cn-hangzhou"}',
    status: 'enable',
    protocolEditorKind: 'raw',
    agUiUrl: '',
    chatUrl: '',
    chatModel: '',
    agentCard: '{}',
    customProtocol: 'custom',
    customProtocolVersion: '1.0.0',
    customDescriptorMediaType: 'application/json',
    customNativeDescriptor: '{"name":"demo"}',
    endpointSourceMode: 'runtime-declared',
    declaredEndpoints: [],
    callInterfaces: JSON.stringify(CALL_INTERFACES),
    basedOnVersion: ' 0.9.0 ',
    author: ' author ',
    changeDescription: ' first draft ',
    ...overrides,
  };
}

function parseInterface(result: { callInterfaces?: string }): AgentCallInterface {
  return JSON.parse(result.callInterfaces || '[]')[0];
}

describe('Agent Console editor model', () => {
  it('accepts nullable response fields and effective Endpoint defaults in the editor', () => {
    const callInterface: AgentCallInterface = {
      protocol: 'custom',
      protocolVersion: null,
      descriptorMediaType: 'application/json',
      nativeDescriptor: { method: 'invoke' },
      endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      endpointSets: [{
        source: 'DECLARED',
        sourceRevision: null,
        lastUpdatedTime: null,
        endpoints: [{
          uri: 'https://example.com/rpc', transport: 'HTTP',
          priority: 0, weight: 1, healthy: true, enabled: true,
          metadata: null, bindings: null,
        }],
      }],
    };
    const expected = [{ uri: 'https://example.com/rpc', transport: 'HTTP' }];
    const editor = callInterfacesToEditorValues([callInterface]);
    expect(editor.customProtocolVersion).toBe('');
    expect(editor.declaredEndpoints).toEqual(expected);
    expect(callInterfacesToProtocolEditors([callInterface])[0].declaredEndpoints).toEqual(expected);
    expect(JSON.parse(editor.callInterfaces || '[]')[0].endpointSets[0].endpoints[0].healthy).toBe(true);
  });

  it('builds the complete initial draft with raw direct content', () => {
    expect(buildDraftCreateData('public', values(), true, 'direct')).toEqual({
      namespaceId: 'public',
      agentName: 'demo-agent',
      version: '1.0.0',
      author: 'author',
      changeDescription: 'first draft',
      callInterfaces: JSON.stringify(CALL_INTERFACES),
      displayName: 'Demo',
      description: 'Description',
      iconUrl: 'https://example.com/icon.png',
      provider: '{"name":"Provider","url":"https://example.com"}',
      tags: '["alpha","beta","alpha"]',
      extensions: '{"region":"cn-hangzhou"}',
    });
  });

  it('normalizes an A2A 1.0 Agent Card and derives HTTP+JSON endpoints', () => {
    const result = buildDraftCreateData('public', values({
      protocolEditorKind: 'a2a',
      endpointSourceMode: 'declared-runtime',
      agentCard: JSON.stringify({
        name: 'ignored-name',
        version: 'ignored-version',
        description: 'Research assistant',
        supportedInterfaces: [
          {
            url: 'https://agent.example.com/a2a',
            protocolBinding: 'HTTP+JSON',
            protocolVersion: '0.3',
            customField: true,
          },
          {
            url: 'https://agent.example.com:443/duplicate',
            transport: 'HTTP+JSON',
            protocolVersion: '0.3',
          },
          {
            url: 'ws://stream.example.com/a2a',
            protocolBinding: 'WebSocket',
            protocolVersion: '0.3',
          },
        ],
        capabilities: { streaming: true },
        defaultInputModes: ['text/plain'],
        defaultOutputModes: ['text/plain'],
        skills: [],
        extensionField: 'preserved',
      }),
    }), true, 'direct');
    const callInterface = parseInterface(result);

    expect(callInterface.protocol).toBe('a2a');
    expect(callInterface.protocolVersion).toBe('0.3');
    expect(callInterface.descriptorMediaType).toBe('application/json');
    expect(callInterface.endpointSourceOrder).toEqual(['DECLARED', 'RUNTIME']);
    expect(callInterface.endpointSets?.[0].endpoints).toEqual([
      { uri: 'https://agent.example.com/a2a', transport: 'HTTP+JSON' },
      { uri: 'ws://stream.example.com/a2a', transport: 'WebSocket' },
    ]);
    const card = callInterface.nativeDescriptor as Record<string, unknown>;
    expect(card.name).toBe('demo-agent');
    expect(card.version).toBe('1.0.0');
    expect(card.extensionField).toBe('preserved');
    expect(card.url).toBe('https://agent.example.com/a2a');
    expect(card.preferredTransport).toBe('HTTP+JSON');
    expect(card.protocolVersion).toBe('0.3');
    expect((card.supportedInterfaces as Array<Record<string, unknown>>)[0]).toMatchObject({
      protocolBinding: 'HTTP+JSON',
      transport: 'HTTP+JSON',
      customField: true,
    });
  });

  it('normalizes legacy A2A root and additional interfaces without dropping fields', () => {
    const callInterface = parseInterface(buildDraftCreateData('public', values({
      protocolEditorKind: 'a2a',
      agentCard: JSON.stringify({
        url: 'http://legacy.example.com/a2a',
        preferredTransport: 'HTTP+JSON',
        protocolVersion: '0.2',
        additionalInterfaces: [
          { url: 'wss://stream.example.com/a2a' },
          { url: 'https://api.example.com:8443/a2a', protocolBinding: 'HTTP+JSON' },
        ],
      }),
    }), true, 'direct'));

    expect(callInterface.endpointSets?.[0].endpoints).toEqual([
      { uri: 'http://legacy.example.com/a2a', transport: 'HTTP+JSON' },
      { uri: 'wss://stream.example.com/a2a', transport: 'HTTP+JSON' },
      { uri: 'https://api.example.com:8443/a2a', transport: 'HTTP+JSON' },
    ]);
    expect(callInterface.nativeDescriptor).toMatchObject({
      name: 'demo-agent',
      version: '1.0.0',
      description: '',
      capabilities: {},
      defaultInputModes: [],
      defaultOutputModes: [],
      skills: [],
    });
  });

  describe('OpenAI-compatible Chat Completions', () => {
    const protocol = 'openai-chat-completions';
    const url = 'https://gateway.example.com/team-a/v1/chat/completions';
    const endpoint = { uri: url, transport: 'HTTP' };
    const preset: AgentCallInterface = {
      protocol,
      descriptorMediaType: 'application/json',
      nativeDescriptor: { url, model: 'support-bot', streaming: true },
      endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      endpointSets: [{ source: 'DECLARED', endpoints: [endpoint] }],
    };

    it('uses one HTTP endpoint and updates both URL projections on edit', () => {
      const editor = {
        ...createStructuredProtocolEditor(protocol),
        chatUrl: '  ' + url + '  ',
        chatModel: ' support-bot ',
        chatStreaming: true,
      };
      const draft = buildDraftCreateData('public', values(), true, 'direct', [editor]);
      expect(parseInterface(draft)).toEqual(preset);
      expect(formatProtocolLabel(protocol)).toBe('OpenAI-compatible Chat Completions');
      const editors = callInterfacesToProtocolEditors([preset]);
      const next = 'http://[::1]:8080/a%2Fb?route[]=one&route[]=two';
      editors[0].chatUrl = next;
      editors[0].endpointSourceMode = 'runtime-declared';
      expect(parseInterface(buildDraftUpdateData('public', values(), editors))).toEqual({
        ...preset,
        endpointSourceOrder: ['RUNTIME', 'DECLARED'],
        nativeDescriptor: { url: next, model: 'support-bot', streaming: true },
        endpointSets: [{ source: 'DECLARED', endpoints: [{ uri: next, transport: 'HTTP' }] }],
      });
      expect(() => buildDraftCreateData('public', values(), true, 'direct', [editor, editor]))
        .toThrow('protocol must be unique: openai-chat-completions');
    });

    it.each([undefined, false, true])('round-trips streaming=%s without a model', (chatStreaming) => {
      const chatUrl = 'https://Gateway.example.com/custom%2Froute?version=1';
      const draft = buildDraftCreateData('public', values({
        protocolEditorKind: protocol, chatUrl, chatModel: ' ', chatStreaming,
      }), true, 'direct');
      const saved = parseInterface(draft);
      expect(saved.nativeDescriptor).toEqual(chatStreaming === undefined
        ? { url: chatUrl } : { url: chatUrl, streaming: chatStreaming });
      const canonical: AgentCallInterface = {
        ...saved, protocolVersion: null,
        endpointSets: [{ source: 'DECLARED', endpoints: [{
          uri: 'https://gateway.example.com:443/custom%2Froute?version=1',
          transport: 'HTTP', enabled: true, healthy: true, priority: 0, weight: 1,
          metadata: null, bindings: null,
        }] }],
      };
      const single = callInterfacesToEditorValues([canonical]);
      const editors = callInterfacesToProtocolEditors([canonical]);
      for (const form of [single, editors[0]]) {
        expect(form).toMatchObject({ protocolEditorKind: protocol, chatUrl, chatModel: '' });
        expect(form.chatStreaming).toBe(chatStreaming);
      }
      expect(parseInterface(buildDraftUpdateData('public', values(single)))).toEqual(saved);
      expect(parseInterface(buildDraftUpdateData('public', values(), editors))).toEqual(saved);
    });

    it.each([
      '', '/v1/chat/completions', 'ftp://gateway.example.com:90/chat',
      'http://example.com:65536/chat', 'https://user:pass@example.com/chat',
      url + '#fragment', url + '?api_key=secret', url + '?access%5Ftoken=secret',
      url + '?route=support&X-API-Key=secret',
    ])('rejects invalid or credential-bearing address %#', (chatUrl) => {
      expect(() => buildDraftCreateData('public', values({
        protocolEditorKind: protocol, chatUrl,
      }), true, 'direct')).toThrow('Chat Completions URL');
    });

    it.each([
      'client_secret', 'refresh_token', 'Client-Secret', 'REFRESH-TOKEN',
      'clientSecret', 'refreshToken', 'ClIeNt%5FSeCrEt', 'REFRESH%5ftoKEN',
    ])(
      'rejects %s on create and edit without exposing the URL',
      (key) => {
        const chatUrl = url + '?team=a&' + key + '=demo';
        const create = { ...createStructuredProtocolEditor(protocol), chatUrl };
        const [edit] = callInterfacesToProtocolEditors([preset]);
        edit.chatUrl = chatUrl;
        const message = /^Remove credentials from the Chat Completions URL$/;
        expect(() => buildDraftCreateData('public', values(), true, 'direct', [create]))
          .toThrow(message);
        expect(() => buildDraftUpdateData('public', values(), [edit])).toThrow(message);
      },
    );

    it.each([
      'api-version=2025-01-01&team=a',
      'pageToken=next&key=region&client.secret=label&refresh.token=label',
      'max_tokens=1024&token_limit=512&keyspace=a&route=token%2Fsecret&team=a&team=b',
    ])('preserves non-sensitive query parameters in both URL projections: %s', (query) => {
      const chatUrl = url + '?' + query;
      const editor = { ...createStructuredProtocolEditor(protocol), chatUrl };
      const saved = parseInterface(buildDraftCreateData('public', values(), true, 'direct', [editor]));
      expect(saved.nativeDescriptor).toEqual({ url: chatUrl });
      expect(saved.endpointSets?.[0].endpoints[0].uri).toBe(chatUrl);
      const editors = callInterfacesToProtocolEditors([saved]);
      expect(editors[0].protocolEditorKind).toBe(protocol);
      expect(parseInterface(buildDraftUpdateData('public', values(), editors))).toEqual(saved);
    });

    it('does not echo credentials in Chat Completions URL errors', () => {
      expect(() => validateChatUrl('https://user:secret@example.com/chat'))
        .toThrow(/^Invalid Chat Completions URL$/);
    });

    it('keeps the model and omitted streaming capability on a description-only draft save', () => {
      const chat = { ...preset, nativeDescriptor: { url, model: 'support-bot' } };
      const editors = callInterfacesToProtocolEditors([chat]);
      expect(editors[0].protocolEditorKind).toBe(protocol);
      const changeDescription = 'Clarify the deployment description';
      const update = buildDraftUpdateData('public', values({ changeDescription }), editors);
      expect(update.changeDescription).toBe(changeDescription);
      expect(JSON.parse(update.callInterfaces)).toEqual([chat]);
    });

    it.each([false, true])('preserves Custom DECLARED set presence (%s) until edited', (present) => {
      const original: AgentCallInterface = {
        protocol,
        descriptorMediaType: 'application/json',
        nativeDescriptor: { url, extra: true },
        endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      };
      if (present) {
        original.endpointSets = [{ source: 'DECLARED', endpoints: [] }];
      }
      const editors = callInterfacesToProtocolEditors([original]);
      const single = callInterfacesToEditorValues([original]);
      const changeDescription = 'Only change the description';
      expect(editors[0].protocolEditorKind).toBe('custom');
      for (const update of [
        buildDraftUpdateData('public', values({ changeDescription }), editors),
        buildDraftUpdateData('public', values({ ...single, changeDescription })),
      ]) {
        expect(update.changeDescription).toBe(changeDescription);
        expect(JSON.parse(update.callInterfaces)).toStrictEqual([original]);
      }
      editors[0].declaredEndpoints = [endpoint];
      expect(parseInterface(buildDraftUpdateData('public', values(), editors))).toEqual({
        ...original, endpointSets: [{ source: 'DECLARED', endpoints: [endpoint] }],
      });
    });

    it('rebuilds an edited Custom descriptor without changing adjacent interfaces', () => {
      const original = { ...preset, nativeDescriptor: { url, extra: true } };
      const nativeDescriptor = { url, extra: false };
      const customNativeDescriptor = JSON.stringify(nativeDescriptor);
      const single = callInterfacesToEditorValues([original]);
      const updated = buildDraftUpdateData('public', values({ ...single, customNativeDescriptor }));
      expect(parseInterface(updated)).toEqual({ ...original, nativeDescriptor });

      const editors = callInterfacesToProtocolEditors([...CALL_INTERFACES, original]);
      editors[1].customNativeDescriptor = customNativeDescriptor;
      const multi = buildDraftUpdateData('public', values(), editors);
      expect(JSON.parse(multi.callInterfaces)).toStrictEqual([
        ...CALL_INTERFACES, { ...original, nativeDescriptor },
      ]);
    });

    it('uses the selected preset after switching away from Custom', () => {
      const original = { ...preset, nativeDescriptor: { url, extra: true } };
      const [editor] = callInterfacesToProtocolEditors([original]);
      editor.protocolEditorKind = protocol;
      editor.chatUrl = url;
      const updated = buildDraftUpdateData('public', values(), [editor]);
      expect(parseInterface(updated)).toEqual({ ...preset, nativeDescriptor: { url } });
    });

    const customCases: Partial<AgentCallInterface>[] = [
      { protocol: protocol.toUpperCase() }, { protocolVersion: '1' },
      { descriptorMediaType: 'application/vnd.example+json' },
      { nativeDescriptor: { url, extra: true } }, { nativeDescriptor: { url, streaming: 'false' } },
      { nativeDescriptor: { url, model: 42 } }, { nativeDescriptor: { url, model: ' alias ' } },
      { nativeDescriptor: { url, model: 'support-bot', streaming: false, deployment: 'west' } },
      { nativeDescriptor: { url: url + '?other=1' } },
      { endpointSets: undefined },
      ...[
        [{ ...endpoint, transport: 'HTTP+SSE' }],
        [endpoint, { uri: 'https://backup.example.com/chat', transport: 'HTTP' }],
        [{ ...endpoint, priority: 2, weight: 3, metadata: { zone: 'west' } }],
      ].map(endpoints => ({ endpointSets: [{ source: 'DECLARED' as const, endpoints }] })),
    ];
    it.each(customCases)('preserves Custom interface %# on a description-only save', (overrides) => {
      const original = { ...preset, ...overrides };
      const editors = callInterfacesToProtocolEditors([original]);
      const single = callInterfacesToEditorValues([original]);
      expect(editors[0].protocolEditorKind).toBe('custom');
      expect(single.protocolEditorKind).toBe('custom');
      const changeDescription = 'Update the draft description only';
      const updates = [
        buildDraftUpdateData('public', values({ ...single, changeDescription })),
        buildDraftUpdateData('public', values({ changeDescription }), editors),
      ];
      for (const update of updates) {
        expect(update.changeDescription).toBe(changeDescription);
        expect(JSON.parse(update.callInterfaces)).toEqual([original]);
      }
    });
  });

  it('builds and reopens an AG-UI preset with the complete run URL', () => {
    const runUrl = 'https://agents.example.com/support/run';
    const callInterface = parseInterface(buildDraftCreateData('public', values({
      protocolEditorKind: 'ag-ui',
      agUiUrl: `  ${runUrl}  `,
      endpointSourceMode: 'declared-runtime',
    }), true, 'direct'));

    expect(callInterface).toEqual({
      protocol: 'ag-ui',
      descriptorMediaType: 'application/json',
      nativeDescriptor: { url: runUrl },
      endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      endpointSets: [{
        source: 'DECLARED',
        endpoints: [{ uri: runUrl, transport: 'HTTP+SSE' }],
      }],
    });

    const editors = callInterfacesToProtocolEditors([callInterface]);
    expect(editors).toHaveLength(1);
    expect(editors[0]).toMatchObject({ protocolEditorKind: 'ag-ui', agUiUrl: runUrl });
    expect(callInterfacesToEditorValues([callInterface])).toMatchObject({
      protocolEditorKind: 'ag-ui',
      agUiUrl: runUrl,
    });
    const rebuilt = parseInterface(buildDraftUpdateData('public', values(), editors));
    expect(rebuilt).toEqual(callInterface);

    const serverCanonicalized: AgentCallInterface = {
      ...callInterface,
      protocolVersion: null,
      endpointSets: [{
        source: 'DECLARED',
        sourceRevision: null,
        lastUpdatedTime: null,
        endpoints: [{
          uri: 'https://agents.example.com:443/support/run',
          transport: 'HTTP+SSE',
          priority: 0,
          weight: 1,
          healthy: true,
          enabled: true,
          metadata: null,
          bindings: null,
        }],
      }],
    };
    expect(callInterfacesToProtocolEditors([serverCanonicalized])[0]).toMatchObject({
      protocolEditorKind: 'ag-ui',
      agUiUrl: runUrl,
    });
    expect(callInterfacesToEditorValues([serverCanonicalized])).toMatchObject({
      protocolEditorKind: 'ag-ui',
      agUiUrl: runUrl,
    });
  });

  it('keeps custom ag-ui drafts in custom mode and preserves data on a description-only save', () => {
    const customAgUi: AgentCallInterface = {
      protocol: 'ag-ui',
      protocolVersion: '2025-01',
      descriptorMediaType: 'application/json',
      nativeDescriptor: {
        url: 'https://agents.example.com/support/run',
        capabilities: { streaming: true },
      },
      endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      endpointSets: [{
        source: 'DECLARED',
        endpoints: [
          { uri: 'https://agents.example.com/support/run', transport: 'HTTP+SSE' },
          { uri: 'https://backup.example.com/support/run', transport: 'HTTP+SSE' },
        ],
      }],
    };
    const editors = callInterfacesToProtocolEditors([customAgUi]);
    expect(editors[0]).toMatchObject({
      protocolEditorKind: 'custom',
      customProtocol: 'ag-ui',
      customProtocolVersion: '2025-01',
    });
    expect(callInterfacesToEditorValues([customAgUi])).toMatchObject({
      protocolEditorKind: 'custom',
      customProtocol: 'ag-ui',
      customProtocolVersion: '2025-01',
    });

    const rebuilt = parseInterface(buildDraftUpdateData('public', values({
      changeDescription: 'Updated draft description only',
    }), editors));
    expect(rebuilt).toEqual(customAgUi);

    const upperCaseProtocol: AgentCallInterface = {
      protocol: 'AG-UI',
      descriptorMediaType: 'application/json',
      nativeDescriptor: { url: 'https://agents.example.com/support/run' },
      endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      endpointSets: [{
        source: 'DECLARED',
        endpoints: [{ uri: 'https://agents.example.com/support/run', transport: 'HTTP+SSE' }],
      }],
    };
    expect(callInterfacesToProtocolEditors([upperCaseProtocol])[0].protocolEditorKind).toBe('custom');
    expect(callInterfacesToEditorValues([upperCaseProtocol]).protocolEditorKind).toBe('custom');

    const runtimeOnly: AgentCallInterface = {
      protocol: 'ag-ui',
      descriptorMediaType: 'application/json',
      nativeDescriptor: { capabilities: { streaming: true } },
      endpointSourceOrder: ['RUNTIME', 'DECLARED'],
      endpointSets: [{
        source: 'RUNTIME',
        endpoints: [{ uri: 'https://runtime.example.com/support/run', transport: 'HTTP+SSE' }],
      }],
    };
    const runtimeEditors = callInterfacesToProtocolEditors([runtimeOnly]);
    expect(runtimeEditors[0].protocolEditorKind).toBe('custom');
    expect(callInterfacesToEditorValues([runtimeOnly]).protocolEditorKind).toBe('custom');
    expect(parseInterface(buildDraftUpdateData('public', values({
      changeDescription: 'Save runtime-only draft metadata',
    }), runtimeEditors))).toMatchObject({
      protocol: 'ag-ui',
      nativeDescriptor: { capabilities: { streaming: true } },
      endpointSourceOrder: ['RUNTIME', 'DECLARED'],
    });

    const octalVsDecimalCustom: AgentCallInterface = {
      protocol: 'ag-ui',
      descriptorMediaType: 'application/json',
      nativeDescriptor: { url: 'https://010.0.0.1/run' },
      endpointSourceOrder: ['DECLARED', 'RUNTIME'],
      endpointSets: [{
        source: 'DECLARED',
        endpoints: [{ uri: 'https://8.0.0.1:443/run', transport: 'HTTP+SSE' }],
      }],
    };
    const octalEditors = callInterfacesToProtocolEditors([octalVsDecimalCustom]);
    expect(octalEditors[0].protocolEditorKind).toBe('custom');
    expect(callInterfacesToEditorValues([octalVsDecimalCustom]).protocolEditorKind).toBe('custom');
    expect(parseInterface(buildDraftUpdateData('public', values({
      changeDescription: 'Description-only save with ambiguous numeric host',
    }), octalEditors))).toEqual(octalVsDecimalCustom);
  });

  it('round-trips escaped paths, array queries, and bracketed IPv6 hosts in AG-UI run URLs', () => {
    for (const validUrl of [
      'https://agents.example.com/support/my%20agent?team=core&redirect=a%2Fb',
      'https://agents.example.com/team%5B1%5D/run',
      'https://agents.example.com/run?arr[]=1',
      'https://[::1]:8443/run?arr[]=1',
      'https://[::ffff:192.0.2.1]:8443/run',
    ]) {
      expect(validateAgUiRunUrl(`  ${validUrl}  `)).toBe(validUrl);
      const callInterface = parseInterface(buildDraftCreateData('public', values({
        protocolEditorKind: 'ag-ui',
        agUiUrl: validUrl,
      }), true, 'direct'));
      expect(callInterface.nativeDescriptor).toEqual({ url: validUrl });
      const editors = callInterfacesToProtocolEditors([callInterface]);
      expect(editors[0].protocolEditorKind).toBe('ag-ui');
      expect(editors[0].agUiUrl).toBe(validUrl);
      expect(parseInterface(buildDraftUpdateData('public', values({
        protocolEditorKind: 'ag-ui',
        agUiUrl: validUrl,
      }), editors))).toEqual(callInterface);
    }
  });

  it.each([
    ['', 'AG-UI run URL is required'],
    ['/support/run', 'Invalid Endpoint URI'],
    ['agents.example.com/support/run', 'Invalid Endpoint URI'],
    ['https:agents.example.com/support/run', 'Invalid Endpoint URI'],
    ['https://agents.example.com:0/run', 'Invalid Endpoint URI'],
    ['https://agents.example.com:65536/run', 'Invalid Endpoint URI'],
    ['https://agents.example.com:/run', 'Invalid Endpoint URI'],
    ['https://agent_svc.example.com/run', 'Invalid Endpoint URI'],
    ['https://-agent.example.com/run', 'Invalid Endpoint URI'],
    ['https://agent-.example.com/run', 'Invalid Endpoint URI'],
    ['https://a..b.example.com/run', 'Invalid Endpoint URI'],
    ['https://agents.example.com/team[1]/run', 'Invalid Endpoint URI'],
    ['https://[192.0.2.1::]/run', 'Invalid Endpoint URI'],
    ['https://[2001:db8:192.0.2.1::1]/run', 'Invalid Endpoint URI'],
    ['ws://agents.example.com/support/run', 'Invalid AG-UI run URL'],
    ['https://user:pass@agents.example.com/support/run', 'Invalid Endpoint URI'],
    ['https://agents.example.com/support/run#fragment', 'Invalid Endpoint URI'],
  ])('rejects invalid AG-UI run URL %j', (agUiUrl, message) => {
    expect(() => buildDraftCreateData('public', values({
      protocolEditorKind: 'ag-ui',
      agUiUrl,
    }), true, 'direct')).toThrow(message);
  });

  it('projects one complete A2A AgentCard into an import-only initial draft', () => {
    const projection = projectA2aAgentCard(JSON.stringify({
      name: 'Research Assistant Agent',
      version: '0.3.0',
      description: 'Research with citations',
      provider: {
        organization: 'Nacos Labs',
        url: 'https://nacos.io',
      },
      supportedInterfaces: [{
        url: 'https://agent.example.com/a2a',
        protocolBinding: 'HTTP+JSON',
        protocolVersion: '0.3',
      }],
      skills: [
        { tags: ['research', 'citations'] },
        { tags: ['citations', 'academic'] },
      ],
    }));

    expect(projection).toMatchObject({
      agentName: 'Research Assistant Agent',
      version: '0.3.0',
      displayName: 'Research Assistant Agent',
      description: 'Research with citations',
      providerName: 'Nacos Labs',
      providerUrl: 'https://nacos.io',
      tags: 'research, citations, academic',
      protocolEditor: { protocolEditorKind: 'a2a' },
    });
    const importedValues = values({
      ...projection,
      agentCard: projection.protocolEditor.agentCard,
      protocolEditorKind: 'a2a',
    });
    const result = buildDraftCreateData('public', importedValues, true, 'direct');
    expect(result).toMatchObject({
      agentName: 'Research Assistant Agent',
      version: '0.3.0',
      displayName: 'Research Assistant Agent',
      description: 'Research with citations',
      provider: '{"name":"Nacos Labs","url":"https://nacos.io"}',
      tags: '["research","citations","academic"]',
    });
  });

  it('accepts trailing commas in A2A imports and uses the visible fallback version', () => {
    const projection = projectA2aAgentCard(`{
      "name": "Research Assistant Agent",
      "description": "Keeps comma-like text,}",
      "supportedInterfaces": [{
        "url": "https://research-agent.example.com/a2a/v1",
        "protocolBinding": "HTTP+JSON",
        "protocolVersion": "0.3",
      },],
    }`, '0.0.1');
    const card = JSON.parse(projection.protocolEditor.agentCard) as Record<string, unknown>;

    expect(projection.version).toBe('0.0.1');
    expect(card).toMatchObject({
      name: 'Research Assistant Agent',
      version: '0.0.1',
      description: 'Keeps comma-like text,}',
    });
    expect(projection.protocolEditor.declaredEndpoints).toEqual([
      {
        uri: 'https://research-agent.example.com/a2a/v1',
        transport: 'HTTP+JSON',
      },
    ]);
  });

  it('prefers an explicit AgentCard version and defaults custom endpoints to HTTP', () => {
    const projection = projectA2aAgentCard(JSON.stringify({
      name: 'versioned-agent',
      version: '2.1.0',
      supportedInterfaces: [{
        url: 'https://agent.example.com/a2a',
        protocolBinding: 'HTTP+JSON',
        protocolVersion: '1.0',
      }],
    }), '0.0.1');

    expect(projection.version).toBe('2.1.0');
    expect(createStructuredProtocolEditor('custom').declaredEndpoints).toEqual([
      { uri: '', transport: 'HTTP' },
    ]);
  });

  it('builds ordered unique structured protocols for a new Agent', () => {
    const a2a = createStructuredProtocolEditor('a2a', JSON.stringify({
      name: 'demo-agent',
      version: '1.0.0',
      supportedInterfaces: [{
        url: 'https://agent.example.com/a2a',
        protocolBinding: 'HTTP+JSON',
        protocolVersion: '0.3',
      }],
    }));
    const agUi = {
      ...createStructuredProtocolEditor('ag-ui'),
      agUiUrl: 'https://agents.example.com/support/run',
    };
    const custom = {
      ...createStructuredProtocolEditor('custom'),
      customProtocol: 'json-rpc',
      customProtocolVersion: '2.0',
      customNativeDescriptor: '{"method":"invoke"}',
      endpointSourceMode: 'runtime-declared' as const,
      declaredEndpoints: [],
    };
    const chat = {
      ...createStructuredProtocolEditor('openai-chat-completions'),
      chatUrl: 'https://gateway.example.com/chat',
    };
    const result = buildDraftCreateData('public', values(), true, 'direct', [a2a, agUi, custom, chat]);
    const callInterfaces = JSON.parse(result.callInterfaces || '[]') as AgentCallInterface[];

    expect(callInterfaces.map((item) => item.protocol)).toEqual([
      'a2a', 'ag-ui', 'json-rpc', 'openai-chat-completions',
    ]);
    const editors = callInterfacesToProtocolEditors(callInterfaces);
    expect(editors.map((item) => item.protocolEditorKind)).toEqual([
      'a2a', 'ag-ui', 'custom', 'openai-chat-completions',
    ]);
    expect(callInterfaces[2]).toMatchObject({
      protocolVersion: '2.0',
      endpointSourceOrder: ['RUNTIME', 'DECLARED'],
      nativeDescriptor: { method: 'invoke' },
    });
  });

  it('rejects empty and duplicate structured protocol collections', () => {
    expect(() => buildDraftCreateData('public', values(), true, 'direct', []))
      .toThrow('at least one protocol is required');
    const first = {
      ...createStructuredProtocolEditor('custom'),
      customProtocol: 'json-rpc',
      customNativeDescriptor: '{}',
      declaredEndpoints: [],
    };
    expect(() => buildDraftCreateData('public', values(), true, 'direct', [first, first]))
      .toThrow('protocol must be unique: json-rpc');
  });

  it.each([
    ['', 'agentCard is required'],
    ['{}', 'AgentCard name is required'],
    ['{"name":"demo"}', 'AgentCard version is required'],
  ])('rejects incomplete one-step A2A import %#', (agentCard, message) => {
    expect(() => projectA2aAgentCard(agentCard)).toThrow(message);
  });

  it.each([
    ['declared-runtime', ['DECLARED', 'RUNTIME']],
    ['runtime-declared', ['RUNTIME', 'DECLARED']],
  ] as Array<[EndpointSourceMode, string[]]>) (
    'builds custom protocol source mode %s',
    (endpointSourceMode, expected) => {
      const callInterface = parseInterface(buildDraftCreateData('public', values({
        protocolEditorKind: 'custom',
        customProtocol: 'json-rpc',
        customProtocolVersion: ' ',
        customDescriptorMediaType: 'application/json',
        customNativeDescriptor: '["native", "descriptor"]',
        endpointSourceMode,
        declaredEndpoints: [
          { uri: '', transport: '' },
          { uri: 'https://api.example.com/rpc', transport: 'HTTP+JSON' },
          { uri: 'https://api.example.com:443/duplicate', transport: 'HTTP+JSON' },
        ],
      }), true, 'direct'));
      expect(callInterface).toEqual({
        protocol: 'json-rpc',
        descriptorMediaType: 'application/json',
        nativeDescriptor: ['native', 'descriptor'],
        endpointSourceOrder: expected,
        endpointSets: [{ source: 'DECLARED', endpoints: [
          { uri: 'https://api.example.com/rpc', transport: 'HTTP+JSON' },
        ] }],
      });
    },
  );

  it.each([
    ['declared-runtime', ['DECLARED', 'RUNTIME']],
    ['runtime-declared', ['RUNTIME', 'DECLARED']],
  ] as Array<[EndpointSourceMode, string[]]>) (
    'builds A2A protocol source mode %s',
    (endpointSourceMode, expected) => {
      const editor = {
        ...createStructuredProtocolEditor('a2a', JSON.stringify({
          name: 'demo-agent',
          version: '1.0.0',
          protocolVersion: '0.3',
          supportedInterfaces: [{
            url: 'https://agent.example.com/a2a',
            protocolBinding: 'HTTP+JSON',
            protocolVersion: '0.3',
          }],
        })),
        endpointSourceMode,
      };
      const callInterface = parseInterface(buildDraftCreateData(
        'public',
        values(),
        true,
        'direct',
        [editor],
      ));
      expect(callInterface.endpointSourceOrder).toEqual(expected);
    },
  );

  it('omits empty custom endpoints and keeps an explicit protocol version', () => {
    const callInterface = parseInterface(buildDraftCreateData('public', values({
      protocolEditorKind: 'custom',
      customProtocolVersion: ' 2.0 ',
      customNativeDescriptor: '"opaque"',
      declaredEndpoints: [],
    }), true, 'direct'));
    expect(callInterface.protocolVersion).toBe('2.0');
    expect(callInterface.nativeDescriptor).toBe('opaque');
    expect(callInterface.endpointSets?.[0].endpoints).toBeUndefined();
  });

  it('builds a subsequent draft by copying one exact version without metadata', () => {
    expect(buildDraftCreateData('tenant', values(), false, 'copy')).toEqual({
      namespaceId: 'tenant',
      agentName: 'demo-agent',
      version: '1.0.0',
      author: 'author',
      changeDescription: 'first draft',
      basedOnVersion: '0.9.0',
    });
  });

  it('omits optional values and supports a provider without URL', () => {
    const result = buildDraftCreateData('public', values({
      displayName: ' ',
      description: '',
      iconUrl: '',
      providerName: 'Provider',
      providerUrl: '',
      tags: '',
      extensions: '',
      author: '',
      changeDescription: '',
    }), true, 'direct');

    expect(result.displayName).toBeUndefined();
    expect(result.description).toBeUndefined();
    expect(result.iconUrl).toBeUndefined();
    expect(result.provider).toBe('{"name":"Provider"}');
    expect(result.tags).toBeUndefined();
    expect(result.extensions).toBeUndefined();
    expect(result.author).toBeUndefined();
    expect(result.changeDescription).toBeUndefined();
  });

  it('builds exact draft and metadata replacement forms', () => {
    expect(buildDraftUpdateData('public', values())).toEqual({
      namespaceId: 'public',
      agentName: 'demo-agent',
      version: '1.0.0',
      callInterfaces: JSON.stringify(CALL_INTERFACES),
      changeDescription: 'first draft',
    });
    expect(buildMetadataUpdateData('public', values())).toEqual({
      namespaceId: 'public',
      agentName: 'demo-agent',
      displayName: 'Demo',
      description: 'Description',
      iconUrl: 'https://example.com/icon.png',
      provider: '{"name":"Provider","url":"https://example.com"}',
      tags: '["alpha","beta","alpha"]',
      extensions: '{"region":"cn-hangzhou"}',
      status: 'enable',
    });
  });

  it('loads and submits every protocol when editing a multi-protocol draft', () => {
    const callInterfaces: AgentCallInterface[] = [
      {
        protocol: 'a2a',
        protocolVersion: '0.3',
        descriptorMediaType: 'application/json',
        nativeDescriptor: {
          name: 'demo-agent',
          version: '1.0.0',
          protocolVersion: '0.3',
          supportedInterfaces: [{
            url: 'https://agent.example.com/a2a',
            protocolBinding: 'HTTP+JSON',
            protocolVersion: '0.3',
          }],
        },
        endpointSourceOrder: ['DECLARED', 'RUNTIME'],
        endpointSets: [{ source: 'DECLARED', endpoints: [{
          uri: 'https://agent.example.com/a2a',
          transport: 'HTTP+JSON',
        }] }],
      },
      {
        protocol: 'json-rpc',
        protocolVersion: '2.0',
        descriptorMediaType: 'application/json',
        nativeDescriptor: { method: 'invoke' },
        endpointSourceOrder: ['RUNTIME', 'DECLARED'],
      },
    ];

    const editors = callInterfacesToProtocolEditors(callInterfaces);
    expect(editors.map((editor) => editor.protocolEditorKind)).toEqual(['a2a', 'custom']);
    expect(editors[0].endpointSourceMode).toBe('declared-runtime');
    expect(editors[1]).toMatchObject({
      customProtocol: 'json-rpc',
      customProtocolVersion: '2.0',
      endpointSourceMode: 'runtime-declared',
    });

    const updated = JSON.parse(buildDraftUpdateData(
      'public',
      values(),
      editors,
    ).callInterfaces) as AgentCallInterface[];
    expect(updated.map((callInterface) => callInterface.protocol)).toEqual([
      'a2a',
      'json-rpc',
    ]);
    expect(updated[0].endpointSourceOrder).toEqual(['DECLARED', 'RUNTIME']);
    expect(updated[1]).toMatchObject({
      protocolVersion: '2.0',
      nativeDescriptor: { method: 'invoke' },
      endpointSourceOrder: ['RUNTIME', 'DECLARED'],
    });
  });

  it('formats protocol and Endpoint source labels for the Console', () => {
    expect(formatProtocolLabel('a2a')).toBe('A2A');
    expect(formatProtocolLabel('A2A')).toBe('A2A');
    expect(formatProtocolLabel('ag-ui')).toBe('AG-UI');
    expect(formatProtocolLabel('AG-UI')).toBe('AG-UI');
    expect(formatProtocolLabel('json-rpc')).toBe('json-rpc');
    expect(endpointSourceModeLabelKey('declared-runtime'))
      .toBe('agent.endpointSourceDeclaredFirst');
    expect(endpointSourceOrderLabelKey(['RUNTIME', 'DECLARED']))
      .toBe('agent.endpointSourceRuntimeFirst');
    expect(endpointSourceOrderLabelKey(['DECLARED']))
      .toBeNull();
    expect(endpointSourceOrderLabelKey(['RUNTIME']))
      .toBeNull();
  });

  it('keeps editable A2A declared endpoints synchronized with supportedInterfaces', () => {
    const original = JSON.stringify({
      name: 'demo-agent',
      version: '1.0.0',
      protocolVersion: '0.3',
      extension: 'preserved',
      supportedInterfaces: [{
        url: 'https://old.example.com/a2a',
        protocolBinding: 'HTTP+JSON',
        protocolVersion: '0.3',
        extension: 'interface-preserved',
      }],
    });
    expect(a2aDeclaredEndpointsFromAgentCard(original)).toEqual([{
      uri: 'https://old.example.com/a2a',
      transport: 'HTTP+JSON',
    }]);

    const endpoints = [{
      uri: 'https://new.example.com/a2a',
      transport: 'HTTP+JSON',
    }, {
      uri: 'wss://new.example.com/events',
      transport: 'WebSocket',
    }];
    const updatedText = updateA2aAgentCardEndpoints(original, endpoints);
    const updatedCard = JSON.parse(updatedText) as Record<string, unknown>;
    expect(updatedCard).toMatchObject({
      extension: 'preserved',
      url: 'https://new.example.com/a2a',
      preferredTransport: 'HTTP+JSON',
      supportedInterfaces: [{
        url: 'https://new.example.com/a2a',
        protocolBinding: 'HTTP+JSON',
        protocolVersion: '0.3',
        extension: 'interface-preserved',
      }, {
        url: 'wss://new.example.com/events',
        protocolBinding: 'WebSocket',
        protocolVersion: '0.3',
      }],
    });
    expect(updatedCard.additionalInterfaces).toEqual([
      expect.objectContaining({ url: 'wss://new.example.com/events' }),
    ]);

    const editor = createStructuredProtocolEditor('a2a', updatedText);
    expect(editor.declaredEndpoints).toEqual(endpoints);
    const updatedDraft = JSON.parse(buildDraftUpdateData(
      'public',
      values({ protocolEditorKind: 'a2a', agentCard: updatedText }),
      [editor],
    ).callInterfaces) as AgentCallInterface[];
    expect(updatedDraft[0].endpointSets?.[0].endpoints).toEqual(endpoints);
  });

  it.each([
    [values({ agentName: ' ' }), true, 'direct', 'agentName is required'],
    [values({ version: '' }), true, 'direct', 'version is required'],
    [values({ callInterfaces: '' }), true, 'direct', 'callInterfaces is required'],
    [values({ callInterfaces: '{' }), true, 'direct', 'callInterfaces must be valid JSON'],
    [values({ callInterfaces: '{}' }), true, 'direct', 'callInterfaces must be a non-empty JSON array'],
    [values({ callInterfaces: '[]' }), true, 'direct', 'callInterfaces must be a non-empty JSON array'],
    [values({ basedOnVersion: '' }), false, 'copy', 'basedOnVersion is required'],
    [values({ providerName: '', providerUrl: 'https://example.com' }), true, 'direct', 'providerName is required when providerUrl is set'],
    [values({ extensions: '{' }), true, 'direct', 'extensions must be valid JSON'],
    [values({ extensions: '[]' }), true, 'direct', 'extensions must be a JSON object'],
    [values({ extensions: 'null' }), true, 'direct', 'extensions must be a JSON object'],
  ] as const)(
    'rejects invalid common editor combinations %#',
    (formValues, initial, mode, message) => {
      expect(() => buildDraftCreateData('public', formValues, initial, mode)).toThrow(message);
    },
  );

  it.each([
    ['', 'agentCard is required'],
    ['{', 'agentCard must be valid JSON'],
    ['[]', 'agentCard must be a JSON object'],
    ['{"supportedInterfaces":[null]}', 'AgentCard interface must be a JSON object'],
    ['{"supportedInterfaces":[{}]}', 'AgentCard interface url is required'],
    ['{"supportedInterfaces":[{"url":"not-a-url","protocolBinding":"HTTP+JSON","protocolVersion":"1"}]}', 'Invalid Endpoint URI'],
    ['{"supportedInterfaces":[{"url":"https://user:secret@example.com/a2a","protocolBinding":"HTTP+JSON","protocolVersion":"1"}]}', 'Invalid Endpoint URI'],
    ['{"supportedInterfaces":[{"url":"https://example.com/a2a#fragment","protocolBinding":"HTTP+JSON","protocolVersion":"1"}]}', 'Invalid Endpoint URI'],
    ['{"supportedInterfaces":[{"url":"https://example.com/a2a","protocolBinding":"HTTP JSON","protocolVersion":"1"}]}', 'transport must contain 1 to 64 letters, digits, +, or -'],
    ['{"supportedInterfaces":[{"url":"https://example.com/a2a","protocolBinding":"HTTP+JSON"}]}', 'AgentCard interface protocolVersion is required'],
    ['{"url":"ftp://example.com/a2a","preferredTransport":"CUSTOM","protocolVersion":"1"}', 'Invalid Endpoint URI'],
  ])('rejects invalid A2A Agent Card %#', (agentCard, message) => {
    expect(() => buildDraftCreateData('public', values({
      protocolEditorKind: 'a2a',
      agentCard,
    }), true, 'direct')).toThrow(message);
  });

  it.each([
    [values({ protocolEditorKind: 'custom', customProtocol: '' }), 'protocol is required'],
    [values({ protocolEditorKind: 'custom', customDescriptorMediaType: '' }), 'descriptorMediaType is required'],
    [values({ protocolEditorKind: 'custom', customNativeDescriptor: '' }), 'nativeDescriptor is required'],
    [values({ protocolEditorKind: 'custom', customNativeDescriptor: '{' }), 'nativeDescriptor must be valid JSON'],
    [values({ protocolEditorKind: 'custom', customNativeDescriptor: 'null' }), 'nativeDescriptor must not be JSON null'],
    [values({ protocolEditorKind: 'custom', declaredEndpoints: [{ uri: '', transport: 'HTTP+JSON' }] }), 'Endpoint uri is required'],
    [values({ protocolEditorKind: 'custom', declaredEndpoints: [{ uri: 'https://example.com', transport: '' }] }), 'transport is required'],
    [values({ protocolEditorKind: 'custom', declaredEndpoints: [{ uri: 'https://example.com', transport: 'HTTP_JSON' }] }), 'transport must contain 1 to 64 letters, digits, +, or -'],
    [values({ protocolEditorKind: 'custom', declaredEndpoints: [{ uri: 'mailto:test@example.com', transport: 'MAIL' }] }), 'Invalid Endpoint URI'],
  ])('rejects invalid custom interface %#', (formValues, message) => {
    expect(() => buildDraftCreateData('public', formValues, true, 'direct')).toThrow(message);
  });

  it('rejects invalid exact draft and metadata inputs', () => {
    expect(() => buildDraftUpdateData('public', values({ agentName: '' })))
      .toThrow('agentName is required');
    expect(() => buildDraftUpdateData('public', values({ version: '' })))
      .toThrow('version is required');
    expect(() => buildMetadataUpdateData('public', values({ agentName: '' })))
      .toThrow('agentName is required');
    expect(() => buildMetadataUpdateData('public', values({
      providerName: '',
      providerUrl: 'https://example.com',
    }))).toThrow('providerName is required when providerUrl is set');
  });

  it('maps metadata back to an editor without inventing values', () => {
    expect(metadataToEditorValues({
      namespaceId: 'public',
      agentName: 'demo-agent',
      displayName: 'Demo',
      provider: { name: 'Provider', url: 'https://example.com' },
      tags: ['alpha', 'beta'],
      extensions: { region: 'cn-hangzhou' },
      status: 'disable',
    })).toEqual({
      agentName: 'demo-agent',
      version: '',
      displayName: 'Demo',
      description: '',
      iconUrl: '',
      providerName: 'Provider',
      providerUrl: 'https://example.com',
      tags: 'alpha, beta',
      extensions: '{\n  "region": "cn-hangzhou"\n}',
      status: 'disable',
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
    });
    expect(metadataToEditorValues({
      namespaceId: 'public',
      agentName: 'minimal',
      status: 'enable',
    }).extensions).toBe('');
  });

  it('updates Agent status without dropping replacement-style metadata fields', () => {
    const agent = {
      namespaceId: 'public',
      agentName: 'demo-agent',
      displayName: 'Demo Agent',
      description: 'Description',
      iconUrl: 'https://example.com/icon.png',
      provider: { name: 'Provider', url: 'https://example.com' },
      tags: ['alpha', 'beta'],
      extensions: { region: 'cn-hangzhou' },
      status: 'disable' as const,
      owner: 'nacos',
      scope: 'PRIVATE' as const,
    };

    expect(buildAgentStatusUpdateData('public', agent, true)).toEqual({
      namespaceId: 'public',
      agentName: 'demo-agent',
      displayName: 'Demo Agent',
      description: 'Description',
      iconUrl: 'https://example.com/icon.png',
      provider: '{"name":"Provider","url":"https://example.com"}',
      tags: '["alpha","beta"]',
      extensions: '{"region":"cn-hangzhou"}',
      status: 'enable',
    });
    expect(buildAgentStatusUpdateData('public', { ...agent, status: 'enable' }, false).status)
      .toBe('disable');
  });

  it('maps A2A, custom, and multi-interface content back to the right editor', () => {
    const a2a = { ...CALL_INTERFACES[0], protocol: 'A2A' };
    expect(callInterfacesToEditorValues([a2a])).toMatchObject({
      protocolEditorKind: 'a2a',
      agentCard: '{\n  "name": "demo"\n}',
      endpointSourceMode: 'runtime-declared',
      declaredEndpoints: [],
    });
    expect(callInterfacesToEditorValues(CALL_INTERFACES)).toEqual({
      protocolEditorKind: 'custom',
      originalCustomInterface: CALL_INTERFACES[0],
      customProtocol: 'custom',
      customProtocolVersion: '1.0.0',
      customDescriptorMediaType: 'application/json',
      customNativeDescriptor: '{\n  "name": "demo"\n}',
      endpointSourceMode: 'runtime-declared',
      declaredEndpoints: [],
      callInterfaces: callInterfacesToText(CALL_INTERFACES),
    });
    expect(callInterfacesToEditorValues([
      { ...CALL_INTERFACES[0], endpointSourceOrder: ['DECLARED', 'RUNTIME'] },
    ])).toMatchObject({ endpointSourceMode: 'declared-runtime' });
    expect(callInterfacesToEditorValues([
      { ...CALL_INTERFACES[0], endpointSourceOrder: ['RUNTIME', 'DECLARED'] },
    ])).toMatchObject({ endpointSourceMode: 'runtime-declared' });
    expect(callInterfacesToEditorValues([
      { ...CALL_INTERFACES[0], endpointSourceOrder: ['DECLARED', 'RUNTIME'] },
    ])).toMatchObject({ endpointSourceMode: 'declared-runtime' });
    expect(callInterfacesToEditorValues([])).toEqual({
      protocolEditorKind: 'raw',
      callInterfaces: '[]',
    });
    expect(callInterfacesToEditorValues([
      CALL_INTERFACES[0],
      { ...CALL_INTERFACES[0], protocol: 'other' },
    ])).toMatchObject({ protocolEditorKind: 'raw' });
  });

  it('defines lifecycle actions and discovery display helpers', () => {
    const rejectedPipeline = {
      executionId: 'pipeline-1',
      status: 'REJECTED' as const,
      pipeline: [],
    };
    expect(getVersionActions('draft')).toEqual([
      'editDraft',
      'submit',
      'deleteDraft',
    ]);
    expect(getVersionActions('draft', rejectedPipeline, true)).not.toContain('forcePublish');
    expect(getVersionActions('reviewing')).toEqual([]);
    expect(getVersionActions('reviewing', rejectedPipeline, true)).toEqual(['forcePublish']);
    expect(getVersionActions('reviewed')).toEqual(['publish', 'redraft']);
    expect(getVersionActions('reviewed', rejectedPipeline, false))
      .toEqual(['publish', 'redraft']);
    expect(getVersionActions('reviewed', rejectedPipeline, true))
      .toEqual(['publish', 'forcePublish', 'redraft']);
    expect(getVersionActions('reviewed', {
      ...rejectedPipeline,
      status: 'APPROVED',
    }, true)).toEqual(['publish', 'redraft']);
    expect(getVersionActions('online')).toEqual(['offline']);
    expect(getVersionActions('offline')).toEqual(['online']);

    const duplicateInterfaces = [
      ...CALL_INTERFACES,
      { ...CALL_INTERFACES[0], protocolVersion: '2.0.0' },
      { ...CALL_INTERFACES[0], protocol: 'mcp' },
    ];
    expect(getProtocols(duplicateInterfaces)).toEqual(['custom', 'mcp']);
    expect(runtimeCacheKey('1.0.0', 'custom')).toBe('1.0.0@@custom');
    expect(namingDetailPath({
      namespaceId: 'tenant a',
      groupName: 'AI_GROUP',
      serviceName: 'service/name',
    })).toBe('/serviceDetail?serviceName=service%2Fname&groupName=AI_GROUP&namespace=tenant+a');
    expect(callInterfacesToText(CALL_INTERFACES)).toBe(JSON.stringify(CALL_INTERFACES, null, 2));
  });
});

describe('Runtime Endpoint status', () => {
  it.each([
    [false, false, 'DISABLED'],
    [false, true, 'DISABLED'],
    [true, false, 'UNHEALTHY'],
    [true, true, 'AVAILABLE'],
    [undefined, undefined, 'AVAILABLE'],
  ])('derives status from enabled=%s and healthy=%s', (enabled, healthy, expected) => {
    expect(runtimeEndpointStatus({ enabled, healthy })).toBe(expected);
  });
});

describe('Endpoint source preferences', () => {
  it.each([null, [], ['DECLARED'], ['RUNTIME'], ['RUNTIME', 'RUNTIME'], ['OTHER', 'DECLARED']])(
    'rejects an incomplete or invalid definition order %j', (order) => {
      const definition = { ...CALL_INTERFACES[0], endpointSourceOrder: order };
      expect(() => buildDraftCreateData('public', values({
        callInterfaces: JSON.stringify([definition]),
      }), true, 'direct')).toThrow('endpointSourceOrder');
      expect(() => callInterfacesToProtocolEditors([definition as AgentCallInterface]))
        .toThrow('endpointSourceOrder');
      expect(endpointSourceOrderLabelKey(order as AgentCallInterface['endpointSourceOrder'])).toBeNull();
    },
  );
  it('renders a missing detail order safely without assigning a preference', () => {
    expect(endpointSourceOrderLabelKey(undefined)).toBeNull();
  });
});
