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

import { lazy, Suspense, type ComponentProps } from 'react';
import { useTranslation } from 'react-i18next';

const LazyMarkdown = lazy(() => import('react-markdown'));
const LazyMDEditor = lazy(() => import('@uiw/react-md-editor'));
const LazyPreview = lazy(() =>
  import('@uiw/react-md-editor').then(({ default: editor }) => ({ default: editor.Markdown })),
);

function MarkdownLoading() {
  const { t } = useTranslation();
  return (
    <div role="status" className="flex items-center justify-center py-4 text-sm text-muted-foreground">
      {t('common.loading')}
    </div>
  );
}

export function Markdown(props: ComponentProps<typeof LazyMarkdown>) {
  return (
    <Suspense fallback={<MarkdownLoading />}>
      <LazyMarkdown {...props} />
    </Suspense>
  );
}

export function MDEditor(props: ComponentProps<typeof LazyMDEditor>) {
  return (
    <Suspense fallback={<MarkdownLoading />}>
      <LazyMDEditor {...props} />
    </Suspense>
  );
}

MDEditor.Markdown = function Preview(props: ComponentProps<typeof LazyPreview>) {
  return (
    <Suspense fallback={<MarkdownLoading />}>
      <LazyPreview {...props} />
    </Suspense>
  );
};
