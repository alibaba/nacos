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
import { act, Component, createRef, type ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import { afterAll, afterEach, expect, it, vi } from 'vitest';
import { loader, type DiffEditorProps, type EditorProps } from '@monaco-editor/react';
import type { MDEditorProps, RefMDEditor } from '@uiw/react-md-editor';
import { MonacoEditor } from '../config/MonacoEditor';
import { DiffEditor } from '../config/DiffEditor';
import { Editor as LazyMonacoEditor } from '../LazyMonaco';
import { Markdown, MDEditor } from '../LazyMarkdown';

const pending = vi.hoisted(() => {
  function defer() {
    let resolve!: () => void;
    const promise = new Promise<void>((done) => { resolve = done; });
    return { promise, resolve };
  }
  return {
    monaco: defer(),
    markdown: defer(),
  };
});

vi.mock('monaco-editor', async () => {
  await pending.monaco.promise;
  return { editor: {} };
});

type TestEditorProps = Pick<EditorProps, 'language' | 'value' | 'options'> & {
  onChange: (value: string) => void;
};

vi.mock('@monaco-editor/react', () => ({
  loader: { config: vi.fn() },
  Editor: ({ language, value, options, onChange }: TestEditorProps) => (
    <button disabled={options?.readOnly} onClick={() => onChange('changed')}>
      {language}:{value}
    </button>
  ),
  DiffEditor: ({ original, modified, language }: DiffEditorProps) => (
    <output>{language}:{original}/{modified}</output>
  ),
}));

vi.mock('@uiw/react-md-editor', async () => {
  await pending.markdown.promise;
  return {
    default: Object.assign(
      ({ value, onChange, ref }: MDEditorProps & { ref: React.Ref<HTMLButtonElement> }) => (
        <button ref={ref} onClick={() => onChange?.('updated')}>{value}</button>
      ),
      { Markdown: ({ source }: { source: string }) => <strong>{source}</strong> },
    ),
  };
});

vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: () => 'Loading...' }) }));

vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);
const container = document.createElement('div');
const root = createRoot(container);
afterEach(() => act(() => root.render(null)));
afterAll(() => {
  act(() => root.unmount());
  vi.unstubAllGlobals();
});

it('keeps both Monaco placeholders, then forwards language, values and edits', async () => {
  const onChange = vi.fn();
  await act(async () => root.render(<>
    <MonacoEditor value="initial" language="properties" onChange={onChange} />
    <LazyMonacoEditor value="raw" language="yaml" height="320px" />
    <DiffEditor original="old" modified="new" language="json" height="500px" />
  </>));
  expect(container.textContent).toContain('Loading editor...');
  expect(container.textContent).toContain('Loading diff editor...');
  expect(container.querySelector<HTMLElement>('div[style]')?.style.height).toBe('400px');
  const defaultPlaceholder = container.querySelector<HTMLElement>('[role="status"]');
  expect(defaultPlaceholder?.textContent).toBe('Loading...');
  expect(defaultPlaceholder?.style.height).toBe('320px');
  expect(container.lastElementChild?.querySelector<HTMLElement>('div[style]')?.style.height).toBe('500px');
  expect(loader.config).not.toHaveBeenCalled();
  await act(async () => {
    pending.monaco.resolve();
    await vi.dynamicImportSettled();
  });
  expect(loader.config).toHaveBeenCalledExactlyOnceWith({ monaco: expect.objectContaining({ editor: {} }) });
  expect(container.querySelector('output')?.textContent).toBe('json:old/new');
  const button = container.querySelector('button')!;
  expect(button.textContent).toBe('ini:initial');
  act(() => button.click());
  expect(onChange).toHaveBeenCalledWith('changed');
});

it('can close a pending editor and reopen it with fresh props, a ref and preview', async () => {
  const onChange = vi.fn();
  const ref = createRef<RefMDEditor>();
  await act(async () => root.render(<MDEditor value="discarded" />));
  expect(container.querySelector('[role="status"]')?.textContent).toBe('Loading...');
  await act(async () => root.render(null));
  await act(async () => {
    pending.markdown.resolve();
    await vi.dynamicImportSettled();
  });
  expect(container.childNodes).toHaveLength(0);
  await act(async () => root.render(<>
    <MDEditor ref={ref} value="latest" onChange={onChange} />
    <MDEditor.Markdown source="preview" />
  </>));
  await act(async () => { await vi.dynamicImportSettled(); });
  expect(container.querySelector('strong')?.textContent).toBe('preview');
  expect(ref.current).toBe(container.querySelector('button'));
  expect(container.querySelector('button')?.textContent).toBe('latest');
  act(() => container.querySelector('button')!.click());
  expect(onChange).toHaveBeenCalledWith('updated');
});

class Boundary extends Component<{ children: ReactNode }> {
  state = { failed: false };
  static getDerivedStateFromError() { return { failed: true }; }
  render() { return this.state.failed ? 'Unavailable' : this.props.children; }
}

it('passes a failed Markdown import to the surrounding error boundary', async () => {
  vi.doMock('react-markdown', () => { throw new Error('Chunk unavailable'); });
  const caught = vi.fn();
  const host = document.createElement('div');
  const isolated = createRoot(host, { onCaughtError: caught });
  try {
    await act(async () => {
      isolated.render(<Boundary><Markdown>content</Markdown></Boundary>);
    });
    await act(async () => { await vi.dynamicImportSettled(); });
    expect(host.textContent).toBe('Unavailable');
    expect(caught).toHaveBeenCalledOnce();
  } finally {
    act(() => isolated.unmount());
    vi.doUnmock('react-markdown');
  }
});
