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

import { useTranslation } from 'react-i18next';
import type { DiffEditorProps, EditorProps } from '@monaco-editor/react';
import { LazyLoadBoundary } from './LazyLoadBoundary';

// Load the local workers and configure the loader before either editor mounts.
// Share an in-flight import between Editor and DiffEditor, clearing on settle so retries start fresh.
let pendingMonacoSetup: Promise<typeof import('@/monaco-setup')> | null = null;
function loadMonacoSetup() {
  if (!pendingMonacoSetup) {
    pendingMonacoSetup = import('@/monaco-setup').finally(() => {
      pendingMonacoSetup = null;
    });
  }
  return pendingMonacoSetup;
}

const loadEditor = () => loadMonacoSetup().then(({ Editor }) => ({ default: Editor }));
const loadDiffEditor = () => loadMonacoSetup().then(({ DiffEditor }) => ({ default: DiffEditor }));

function EditorFallback({
  height,
  width,
  loading,
}: Pick<EditorProps | DiffEditorProps, 'height' | 'width' | 'loading'>) {
  const { t } = useTranslation();
  if (loading !== undefined) {
    return <div style={{ height, width }}>{loading}</div>;
  }
  return (
    <div
      role="status"
      style={{ height, width }}
      className="flex items-center justify-center py-4 text-sm text-muted-foreground"
    >
      {t('common.loading')}
    </div>
  );
}

export function Editor(props: EditorProps) {
  return (
    <LazyLoadBoundary
      loader={loadEditor}
      componentProps={props}
      fallback={<EditorFallback height={props.height} width={props.width} loading={props.loading} />}
      height={props.height}
      width={props.width}
    />
  );
}

export function DiffEditor(props: DiffEditorProps) {
  return (
    <LazyLoadBoundary
      loader={loadDiffEditor}
      componentProps={props}
      fallback={<EditorFallback height={props.height} width={props.width} loading={props.loading} />}
      height={props.height}
      width={props.width}
    />
  );
}
