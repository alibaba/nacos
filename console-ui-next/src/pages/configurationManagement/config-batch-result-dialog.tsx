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
import { Button } from '@/components/ui/button';
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog';
import type { ConfigBatchOperation, ConfigBatchSummary } from './config-batch-result';

interface ConfigBatchResultDialogProps {
  operation: ConfigBatchOperation;
  summary: ConfigBatchSummary;
  onClose: () => void;
}

export function ConfigBatchResultDialog({ operation, summary, onClose }: ConfigBatchResultDialogProps) {
  const { t } = useTranslation();
  const formatConfig = (item: { group: string; dataId: string }) => `${item.group} / ${item.dataId}`;
  const sections = [
    { key: 'failed', count: summary.failed.length, items: summary.failed.slice(1).map(formatConfig) },
    { key: 'skipped', count: summary.skippedCount, items: summary.skipped.map(formatConfig) },
    { key: 'unprocessed', count: summary.unprocessedCount, items: summary.unprocessed.map(formatConfig) },
    { key: 'unrecognized', count: summary.unrecognizedCount, items: summary.unrecognized.map(({ itemName }) => itemName) },
  ];
  const visibleSections = sections.filter(({ key, count }) =>
    count > 0 || (key === 'unprocessed' && summary.stoppedAt !== undefined),
  );

  return (
    <Dialog open onOpenChange={(open) => {
      if (!open) {
        onClose();
      }
    }}>
      <DialogContent className="max-w-lg">
        <DialogHeader>
          <DialogTitle>{t(operation === 'import' ? 'config.batchResult.importTitle' : 'config.batchResult.cloneTitle')}</DialogTitle>
          <DialogDescription>{t('config.batchResult.written', { count: summary.written })}</DialogDescription>
        </DialogHeader>
        {summary.stoppedAt && (
          <p className="text-sm text-destructive">{t('config.batchResult.stoppedAt', summary.stoppedAt)}</p>
        )}
        <div className="max-h-[50vh] space-y-3 overflow-y-auto">
          {visibleSections.map(({ key, count, items }) => (
            <section key={key} className="space-y-1 text-sm">
              <h3 className="font-medium">{t(`config.batchResult.${key}`, { count })}</h3>
              {items.length > 0 && (
                <ul className="list-disc break-words pl-5 text-muted-foreground">
                  {items.map((item, index) => <li key={`${index}:${item}`}>{item}</li>)}
                </ul>
              )}
            </section>
          ))}
        </div>
        <DialogFooter>
          <Button onClick={onClose}>{t('common.confirm')}</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
