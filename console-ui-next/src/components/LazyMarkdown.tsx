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

import type { ComponentProps, CSSProperties } from 'react';
import { useTranslation } from 'react-i18next';
import { LazyLoadBoundary } from './LazyLoadBoundary';

// Share an in-flight import between MDEditor and MDEditor.Markdown, clearing on settle so retries start fresh.
let pendingMDEditor: Promise<typeof import('@uiw/react-md-editor')> | null = null;
function loadMDEditorModule() {
  if (!pendingMDEditor) {
    pendingMDEditor = import('@uiw/react-md-editor').finally(() => {
      pendingMDEditor = null;
    });
  }
  return pendingMDEditor;
}

const loadMarkdown = () => import('react-markdown');
const loadMDEditor = () => loadMDEditorModule();
const loadPreview = () =>
  loadMDEditorModule().then(({ default: editor }) => ({ default: editor.Markdown }));

type MarkdownProps = ComponentProps<typeof import('react-markdown').default>;
type MDEditorProps = ComponentProps<typeof import('@uiw/react-md-editor').default>;
type PreviewProps = ComponentProps<typeof import('@uiw/react-md-editor').default.Markdown>;

function MarkdownLoading({
  height,
  width,
}: {
  height?: CSSProperties['height'];
  width?: CSSProperties['width'];
}) {
  const { t } = useTranslation();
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

export function Markdown(props: MarkdownProps) {
  return (
    <LazyLoadBoundary
      loader={loadMarkdown}
      componentProps={props}
      fallback={<MarkdownLoading />}
    />
  );
}

export function MDEditor(props: MDEditorProps) {
  const height = props.height ?? props.style?.height;
  const width = props.style?.width;
  return (
    <LazyLoadBoundary
      loader={loadMDEditor}
      componentProps={props}
      fallback={<MarkdownLoading height={height} width={width} />}
      height={height}
      width={width}
    />
  );
}

MDEditor.Markdown = function Preview(props: PreviewProps) {
  const height = props.style?.height;
  const width = props.style?.width;
  return (
    <LazyLoadBoundary
      loader={loadPreview}
      componentProps={props}
      fallback={<MarkdownLoading height={height} width={width} />}
      height={height}
      width={width}
    />
  );
};
