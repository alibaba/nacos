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

/* @vitest-environment happy-dom */
import { act, Component, createRef, useEffect, useState, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterAll, afterEach, expect, it, vi } from 'vitest';
import { loader, type DiffEditorProps, type EditorProps } from '@monaco-editor/react';
import type { MDEditorProps, RefMDEditor } from '@uiw/react-md-editor';
import { MonacoEditor } from '../config/MonacoEditor';
import { DiffEditor } from '../config/DiffEditor';
import { Editor as LazyMonacoEditor, DiffEditor as LazyMonacoDiffEditor } from '../LazyMonaco';
import { Markdown, MDEditor } from '../LazyMarkdown';
import { LazyLoadBoundary } from '../LazyLoadBoundary';

function defer() {
  let resolve!: () => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<void>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

const controls = vi.hoisted(() => ({
  monacoGate: null as Promise<void> | null,
  markdownGate: null as Promise<void> | null,
  monacoShouldFail: false,
  monacoAttempts: 0,
  mdEditorShouldFail: false,
  mdEditorAttempts: 0,
  reactMarkdownShouldFail: false,
  reactMarkdownAttempts: 0,
  mounts: {
    editor: 0,
    diffEditor: 0,
    markdown: 0,
    mdEditor: 0,
    mdPreview: 0,
  },
  unmounts: {
    editor: 0,
    diffEditor: 0,
    markdown: 0,
    mdEditor: 0,
    mdPreview: 0,
  },
}));

vi.mock('@/monaco-setup', async (importOriginal) => {
  controls.monacoAttempts += 1;
  if (controls.monacoShouldFail) {
    throw new Error('Monaco chunk failed');
  }
  return importOriginal();
});

vi.mock('monaco-editor', async () => {
  if (controls.monacoGate) {
    await controls.monacoGate;
  }
  return { editor: {} };
});

type TestEditorProps = Pick<EditorProps, 'language' | 'value' | 'options'> & {
  onChange?: (value: string) => void;
};

vi.mock('@monaco-editor/react', () => ({
  loader: { config: vi.fn() },
  Editor: function MockEditor({ language, value, options, onChange }: TestEditorProps) {
    useEffect(() => {
      controls.mounts.editor += 1;
      return () => { controls.unmounts.editor += 1; };
    }, []);
    return (
      <button type="button" disabled={options?.readOnly} onClick={() => onChange?.('changed')}>
        {language}:{value}
      </button>
    );
  },
  DiffEditor: function MockDiffEditor({ original, modified, language }: DiffEditorProps) {
    useEffect(() => {
      controls.mounts.diffEditor += 1;
      return () => { controls.unmounts.diffEditor += 1; };
    }, []);
    return <output>{language}:{original}/{modified}</output>;
  },
}));

vi.mock('@uiw/react-md-editor', async () => {
  controls.mdEditorAttempts += 1;
  if (controls.mdEditorShouldFail) {
    throw new Error('MDEditor chunk failed');
  }
  if (controls.markdownGate) {
    await controls.markdownGate;
  }
  return {
    default: Object.assign(
      function MockMDEditor({ value, onChange, ref }: MDEditorProps & { ref?: React.Ref<HTMLButtonElement> }) {
        useEffect(() => {
          controls.mounts.mdEditor += 1;
          return () => { controls.unmounts.mdEditor += 1; };
        }, []);
        return (
          <button type="button" ref={ref} onClick={() => onChange?.('updated')}>
            {value}
          </button>
        );
      },
      {
        Markdown: function MockMDPreview({ source }: { source: string }) {
          useEffect(() => {
            controls.mounts.mdPreview += 1;
            return () => { controls.unmounts.mdPreview += 1; };
          }, []);
          return <strong>{source}</strong>;
        },
      },
    ),
  };
});

vi.mock('react-markdown', async () => {
  controls.reactMarkdownAttempts += 1;
  if (controls.reactMarkdownShouldFail) {
    throw new Error('Markdown chunk failed');
  }
  return {
    default: function MockMarkdown({ children }: { children?: ReactNode }) {
      useEffect(() => {
        controls.mounts.markdown += 1;
        return () => { controls.unmounts.markdown += 1; };
      }, []);
      return <article>{children}</article>;
    },
  };
});

const translations: Record<string, string> = {
  'common.loading': 'Loading...',
  'common.loadFailed': 'Failed to load. Please try again.',
  'common.retry': 'Retry',
};

vi.mock('react-i18next', () => ({
  useTranslation: () => ({ t: (key: string) => translations[key] ?? key }),
}));

vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
const container = document.createElement('div');
const root = createRoot(container);
afterEach(() => {
  controls.monacoShouldFail = false;
  controls.mdEditorShouldFail = false;
  controls.reactMarkdownShouldFail = false;
  controls.monacoGate = null;
  controls.markdownGate = null;
  act(() => root.render(null));
});
afterAll(() => {
  act(() => root.unmount());
  vi.unstubAllGlobals();
});

class OuterBoundary extends Component<{ children: ReactNode }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() { return this.state.failed ? 'OuterUnavailable' : this.props.children; }
}

async function flushImports() {
  await act(async () => {
    await vi.dynamicImportSettled();
    await Promise.resolve();
    await Promise.resolve();
  });
}

function resetCounts() {
  controls.mounts.editor = 0;
  controls.mounts.diffEditor = 0;
  controls.mounts.markdown = 0;
  controls.mounts.mdEditor = 0;
  controls.mounts.mdPreview = 0;
  controls.unmounts.editor = 0;
  controls.unmounts.diffEditor = 0;
  controls.unmounts.markdown = 0;
  controls.unmounts.mdEditor = 0;
  controls.unmounts.mdPreview = 0;
}

it('isolates Monaco load failures, preserves form input and placeholders, and recovers on retry', async () => {
  const monacoDeferred = defer();
  controls.monacoGate = monacoDeferred.promise;
  controls.monacoShouldFail = true;
  controls.monacoAttempts = 0;
  const onChange = vi.fn();
  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: () => {} });

  function FormWithMonaco() {
    const [dataId, setDataId] = useState('unsaved-config-id');
    return (
      <OuterBoundary>
        <input
          aria-label="Data ID"
          value={dataId}
          onChange={(e) => setDataId(e.target.value)}
        />
        <MonacoEditor value="initial" language="properties" onChange={onChange} />
        <LazyMonacoEditor value="raw" language="yaml" height="320px" width="600px" />
        <DiffEditor original="old" modified="new" language="json" height="500px" />
      </OuterBoundary>
    );
  }

  try {
    await act(async () => isolated.render(<FormWithMonaco />));
    await flushImports();

    // Local error boundary catches chunk failure; outer boundary does not trip and sibling input stays intact.
    expect(host.textContent).not.toContain('OuterUnavailable');
    const input = host.querySelector<HTMLInputElement>('input[aria-label="Data ID"]')!;
    expect(input.value).toBe('unsaved-config-id');

    const alerts = host.querySelectorAll<HTMLElement>('[role="alert"]');
    expect(alerts).toHaveLength(3);
    expect(alerts[0].style.height).toBe('400px');
    expect(alerts[1].style.height).toBe('320px');
    expect(alerts[1].style.width).toBe('600px');
    expect(alerts[2].style.height).toBe('500px');
    expect(alerts[1].textContent).toContain('Failed to load. Please try again.');

    const initialRetries = host.querySelectorAll<HTMLButtonElement>('[role="alert"] button');
    expect(initialRetries).toHaveLength(3);
    expect(initialRetries[0].type).toBe('button');
    expect(initialRetries[0].textContent).toContain('Retry');

    const attemptsBeforeRetry = controls.monacoAttempts;
    // Retry while still offline: truly invokes dynamic import again and stays local.
    await act(async () => {
      initialRetries[0].click();
      initialRetries[2].click();
    });
    await flushImports();
    expect(controls.monacoAttempts).toBeGreaterThan(attemptsBeforeRetry);
    expect(host.textContent).not.toContain('OuterUnavailable');
    expect(input.value).toBe('unsaved-config-id');
    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(3);
    expect(loader.config).not.toHaveBeenCalled();

    // Network recovers, still pending: retry shows custom & default placeholders with heights.
    controls.monacoShouldFail = false;
    const secondRetries = host.querySelectorAll<HTMLButtonElement>('[role="alert"] button');
    await act(async () => {
      secondRetries[0].click();
      secondRetries[1].click();
      secondRetries[2].click();
    });
    expect(host.textContent).toContain('Loading editor...');
    expect(host.textContent).toContain('Loading diff editor...');
    const defaultPlaceholder = host.querySelector<HTMLElement>('[role="status"]');
    expect(defaultPlaceholder?.textContent).toBe('Loading...');
    expect(defaultPlaceholder?.style.height).toBe('320px');
    expect(defaultPlaceholder?.style.width).toBe('600px');
    expect(loader.config).not.toHaveBeenCalled();

    // Resolve Monaco chunk: editors mount and forward language, values, and edits.
    await act(async () => {
      monacoDeferred.resolve();
      await vi.dynamicImportSettled();
    });
    await flushImports();
    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(0);
    expect(input.value).toBe('unsaved-config-id');
    expect(loader.config).toHaveBeenCalledExactlyOnceWith({ monaco: expect.objectContaining({ editor: {} }) });
    expect(host.querySelector('output')?.textContent).toBe('json:old/new');
    const buttons = host.querySelectorAll<HTMLButtonElement>('button');
    expect(buttons[0]?.textContent).toBe('ini:initial');
    expect(buttons[1]?.textContent).toBe('yaml:raw');
    act(() => buttons[0].click());
    expect(onChange).toHaveBeenCalledWith('changed');
  } finally {
    monacoDeferred.resolve();
    act(() => isolated.unmount());
  }
});

it('isolates Markdown and MDEditor failures, supports pending close/reopen, and recovers with ref and edits', async () => {
  const markdownDeferred = defer();
  controls.markdownGate = markdownDeferred.promise;
  controls.reactMarkdownShouldFail = true;
  controls.mdEditorShouldFail = true;
  controls.reactMarkdownAttempts = 0;
  controls.mdEditorAttempts = 0;

  const onChange = vi.fn();
  const ref = createRef<RefMDEditor>();
  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: () => {} });

  function FormWithMarkdown({ showEditor }: { showEditor: boolean }) {
    const [skillName, setSkillName] = useState('my-skill-draft');
    return (
      <OuterBoundary>
        <input
          aria-label="Skill Name"
          value={skillName}
          onChange={(e) => setSkillName(e.target.value)}
        />
        <Markdown>rendered-doc</Markdown>
        {showEditor && <MDEditor ref={ref} value="draft-md" height={240} onChange={onChange} />}
        {showEditor && <MDEditor.Markdown source="preview-md" style={{ height: '180px' }} />}
      </OuterBoundary>
    );
  }

  try {
    await act(async () => isolated.render(<FormWithMarkdown showEditor />));
    await flushImports();

    expect(host.textContent).not.toContain('OuterUnavailable');
    const input = host.querySelector<HTMLInputElement>('input[aria-label="Skill Name"]')!;
    expect(input.value).toBe('my-skill-draft');

    const alerts = host.querySelectorAll<HTMLElement>('[role="alert"]');
    expect(alerts).toHaveLength(3);
    expect(alerts[1].style.height).toBe('240px');
    expect(alerts[2].style.height).toBe('180px');

    const mdAttemptsBefore = controls.reactMarkdownAttempts;
    const editorAttemptsBefore = controls.mdEditorAttempts;
    // Retry while still failing: truly retries dynamic import, remains isolated, preserves sibling input.
    const firstRetries = host.querySelectorAll<HTMLButtonElement>('[role="alert"] button');
    await act(async () => {
      firstRetries[0].click();
      firstRetries[1].click();
      firstRetries[2].click();
    });
    await flushImports();
    expect(controls.reactMarkdownAttempts).toBeGreaterThan(mdAttemptsBefore);
    expect(controls.mdEditorAttempts).toBeGreaterThan(editorAttemptsBefore);
    expect(host.textContent).not.toContain('OuterUnavailable');
    expect(input.value).toBe('my-skill-draft');
    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(3);

    // Recover: Markdown loads immediately; MDEditor enters pending state and can unmount cleanly before resolve.
    controls.reactMarkdownShouldFail = false;
    controls.mdEditorShouldFail = false;
    const secondRetries = host.querySelectorAll<HTMLButtonElement>('[role="alert"] button');
    await act(async () => {
      secondRetries[0].click();
      secondRetries[1].click();
    });
    // Markdown resolves immediately (not gated by markdownDeferred); flush microtasks without waiting on pending MDEditor.
    await act(async () => {
      await Promise.resolve();
      await Promise.resolve();
      await Promise.resolve();
    });
    expect(host.querySelector('article')?.textContent).toBe('rendered-doc');
    const loadingStatus = host.querySelector<HTMLElement>('[role="status"]');
    expect(loadingStatus?.textContent).toBe('Loading...');
    expect(loadingStatus?.style.height).toBe('240px');

    // Close pending MDEditor, resolve while unmounted, then reopen with fresh props, ref and preview.
    await act(async () => isolated.render(<FormWithMarkdown showEditor={false} />));
    await act(async () => {
      markdownDeferred.resolve();
      await vi.dynamicImportSettled();
    });
    await flushImports();
    expect(host.querySelector('strong')).toBeNull();
    expect(input.value).toBe('my-skill-draft');

    await act(async () => isolated.render(<FormWithMarkdown showEditor />));
    await flushImports();

    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(0);
    expect(input.value).toBe('my-skill-draft');
    expect(host.querySelector('strong')?.textContent).toBe('preview-md');
    const mdButton = host.querySelector<HTMLButtonElement>('button')!;
    expect(ref.current).toBe(mdButton);
    expect(mdButton.textContent).toBe('draft-md');
    act(() => mdButton.click());
    expect(onChange).toHaveBeenCalledWith('updated');
  } finally {
    markdownDeferred.resolve();
    act(() => isolated.unmount());
  }
});

it('does not remount or reset lazy components when parent re-renders with updated props', async () => {
  resetCounts();

  function Parent() {
    const [tick, setTick] = useState(0);
    return (
      <div>
        <button type="button" data-testid="bump" onClick={() => setTick((n) => n + 1)}>
          bump
        </button>
        <span data-testid="tick">{tick}</span>
        <LazyMonacoEditor value={`code-${tick}`} language="yaml" height="300px" />
        <LazyMonacoDiffEditor original={`old-${tick}`} modified={`new-${tick}`} language="json" height="300px" />
        <Markdown>{`md-${tick}`}</Markdown>
        <MDEditor value={`edit-${tick}`} height={200} />
        <MDEditor.Markdown source={`prev-${tick}`} />
      </div>
    );
  }

  await act(async () => root.render(<Parent />));
  await flushImports();

  expect(controls.mounts).toEqual({
    editor: 1,
    diffEditor: 1,
    markdown: 1,
    mdEditor: 1,
    mdPreview: 1,
  });
  expect(controls.unmounts).toEqual({
    editor: 0,
    diffEditor: 0,
    markdown: 0,
    mdEditor: 0,
    mdPreview: 0,
  });

  // Re-render multiple times as form values change.
  const bumpButton = container.querySelector<HTMLButtonElement>('[data-testid="bump"]')!;
  await act(async () => bumpButton.click());
  await act(async () => bumpButton.click());

  expect(container.querySelector('[data-testid="tick"]')?.textContent).toBe('2');
  expect(container.textContent).toContain('yaml:code-2');
  expect(container.textContent).toContain('json:old-2/new-2');
  expect(container.querySelector('article')?.textContent).toBe('md-2');
  expect(container.querySelector('strong')?.textContent).toBe('prev-2');
  expect(controls.mounts).toEqual({
    editor: 1,
    diffEditor: 1,
    markdown: 1,
    mdEditor: 1,
    mdPreview: 1,
  });
  expect(controls.unmounts).toEqual({
    editor: 0,
    diffEditor: 0,
    markdown: 0,
    mdEditor: 0,
    mdPreview: 0,
  });
});

it('retries cleanly after navigating away from a failed load and returning later', async () => {
  let attempt = 0;
  const loadWidget = vi.fn(async () => {
    attempt += 1;
    if (attempt === 1) {
      throw new Error('offline');
    }
    return {
      default: function Widget({ label }: { label: string }) {
        return <span data-testid="widget">{label}</span>;
      },
    };
  });

  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: () => {} });
  try {
    // First visit fails while offline.
    await act(async () => isolated.render(
      <LazyLoadBoundary loader={loadWidget} componentProps={{ label: 'v1' }} fallback={<span>Loading</span>} />,
    ));
    expect(loadWidget).toHaveBeenCalledTimes(1);
    expect(host.querySelector('[role="alert"]')).not.toBeNull();

    // User navigates away (unmount), then comes back after network recovers.
    await act(async () => isolated.render(null));
    await act(async () => isolated.render(
      <LazyLoadBoundary loader={loadWidget} componentProps={{ label: 'v2' }} fallback={<span>Loading</span>} />,
    ));
    expect(loadWidget).toHaveBeenCalledTimes(2);
    expect(host.querySelector('[role="alert"]')).toBeNull();
    expect(host.querySelector('[data-testid="widget"]')?.textContent).toBe('v2');
  } finally {
    act(() => isolated.unmount());
  }
});

it('recovers from a post-load render error without re-fetching the loaded module', async () => {
  let shouldThrowOnRender = true;
  const loadFlakyRender = vi.fn(async () => ({
    default: function FlakyWidget({ label }: { label: string }) {
      if (shouldThrowOnRender) {
        throw new Error('render boom');
      }
      return <span data-testid="recovered">{label}</span>;
    },
  }));

  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: () => {} });
  try {
    await act(async () => isolated.render(
      <LazyLoadBoundary loader={loadFlakyRender} componentProps={{ label: 'ok' }} fallback={<span>Loading</span>} />,
    ));
    expect(loadFlakyRender).toHaveBeenCalledTimes(1);
    expect(host.querySelector('[role="alert"]')).not.toBeNull();

    shouldThrowOnRender = false;
    await act(async () => {
      host.querySelector<HTMLButtonElement>('[role="alert"] button')!.click();
    });
    expect(loadFlakyRender).toHaveBeenCalledTimes(1);
    expect(host.querySelector('[role="alert"]')).toBeNull();
    expect(host.querySelector('[data-testid="recovered"]')?.textContent).toBe('ok');
  } finally {
    act(() => isolated.unmount());
  }
});

it('handles pending unmount followed by rejection and retries cleanly on remount', async () => {
  const firstAttempt = defer();
  let callCount = 0;
  const loadPending = vi.fn(async () => {
    callCount += 1;
    if (callCount === 1) {
      await firstAttempt.promise;
    }
    return {
      default: function ReadyWidget({ label }: { label: string }) {
        return <span data-testid="ready">{label}</span>;
      },
    };
  });

  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: () => {} });
  try {
    await act(async () => isolated.render(
      <LazyLoadBoundary loader={loadPending} componentProps={{ label: 'first' }} fallback={<span>Loading</span>} />,
    ));
    expect(host.textContent).toBe('Loading');

    // Unmount while still pending, then reject the in-flight promise.
    await act(async () => isolated.render(null));
    await act(async () => {
      firstAttempt.reject(new Error('aborted while unmounted'));
      await Promise.resolve();
      await Promise.resolve();
    });

    // Remount later: slot is marked failed, so a fresh load runs and succeeds.
    await act(async () => isolated.render(
      <LazyLoadBoundary loader={loadPending} componentProps={{ label: 'second' }} fallback={<span>Loading</span>} />,
    ));
    expect(loadPending).toHaveBeenCalledTimes(2);
    expect(host.querySelector('[data-testid="ready"]')?.textContent).toBe('second');
  } finally {
    act(() => isolated.unmount());
  }
});

it('reuses a recovered module across concurrent sibling boundaries without redundant loads', async () => {
  let attempt = 0;
  const loadShared = vi.fn(async () => {
    attempt += 1;
    if (attempt === 1) {
      throw new Error('initial failure');
    }
    return {
      default: function SharedWidget({ id }: { id: string }) {
        return <span data-testid={id}>{id}</span>;
      },
    };
  });

  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: () => {} });
  try {
    await act(async () => isolated.render(
      <>
        <LazyLoadBoundary loader={loadShared} componentProps={{ id: 'first' }} fallback={<span>Loading</span>} />
        <LazyLoadBoundary loader={loadShared} componentProps={{ id: 'second' }} fallback={<span>Loading</span>} />
      </>,
    ));
    expect(loadShared).toHaveBeenCalledTimes(1);
    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(2);

    // Retry first sibling -> triggers attempt #2 and succeeds.
    await act(async () => {
      host.querySelectorAll<HTMLButtonElement>('[role="alert"] button')[0].click();
    });
    expect(loadShared).toHaveBeenCalledTimes(2);
    expect(host.querySelector('[data-testid="first"]')?.textContent).toBe('first');
    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(1);

    // Retry second sibling -> immediately reuses already-loaded component without calling loader again.
    await act(async () => {
      host.querySelector<HTMLButtonElement>('[role="alert"] button')!.click();
    });
    expect(loadShared).toHaveBeenCalledTimes(2);
    expect(host.querySelector('[data-testid="second"]')?.textContent).toBe('second');
    expect(host.querySelectorAll('[role="alert"]')).toHaveLength(0);
  } finally {
    act(() => isolated.unmount());
  }
});
