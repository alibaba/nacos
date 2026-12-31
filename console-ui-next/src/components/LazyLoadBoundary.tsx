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

import {
  Component,
  createElement,
  lazy,
  Suspense,
  type ComponentType,
  type CSSProperties,
  type LazyExoticComponent,
  type ReactNode,
} from 'react';
import { useTranslation } from 'react-i18next';
import { AlertCircle, RefreshCw } from 'lucide-react';
import { Button } from '@/components/ui/button';

type ModuleLoader<P extends object> = () => Promise<{ default: ComponentType<P> }>;

interface LazySlot {
  status: 'idle' | 'loaded' | 'failed';
  component: unknown;
}

const lazySlots = new WeakMap<object, LazySlot>();

function getOrInitSlot(loader: object): LazySlot {
  let slot = lazySlots.get(loader);
  if (!slot) {
    slot = { status: 'idle', component: null };
    lazySlots.set(loader, slot);
  }
  return slot;
}

function createFreshLazy<P extends object>(
  loader: ModuleLoader<P>,
  slot: LazySlot,
): LazyExoticComponent<ComponentType<P>> {
  slot.status = 'idle';
  const next = lazy(() => {
    let promise: Promise<{ default: ComponentType<P> }>;
    try {
      promise = loader();
    } catch (error) {
      if (slot.component === next) {
        slot.status = 'failed';
      }
      return Promise.reject(error);
    }
    return promise.then(
      (module) => {
        if (slot.component === next) {
          slot.status = 'loaded';
        }
        return module;
      },
      (error) => {
        if (slot.component === next) {
          slot.status = 'failed';
        }
        throw error;
      },
    );
  });
  slot.component = next;
  return next;
}

function getLazyComponent<P extends object>(
  loader: ModuleLoader<P>,
): LazyExoticComponent<ComponentType<P>> {
  const slot = getOrInitSlot(loader);
  if (!slot.component || slot.status === 'failed') {
    return createFreshLazy(loader, slot);
  }
  return slot.component as LazyExoticComponent<ComponentType<P>>;
}

function retryLazyComponent<P extends object>(
  loader: ModuleLoader<P>,
  failedComponent: LazyExoticComponent<ComponentType<P>>,
): LazyExoticComponent<ComponentType<P>> {
  const slot = getOrInitSlot(loader);
  if (slot.component && slot.status === 'loaded') {
    return slot.component as LazyExoticComponent<ComponentType<P>>;
  }
  if (slot.component && slot.status === 'idle' && slot.component !== failedComponent) {
    return slot.component as LazyExoticComponent<ComponentType<P>>;
  }
  return createFreshLazy(loader, slot);
}

interface LazyErrorFallbackProps {
  height?: CSSProperties['height'];
  width?: CSSProperties['width'];
  onRetry: () => void;
}

function LazyErrorFallback({ height, width, onRetry }: LazyErrorFallbackProps) {
  const { t } = useTranslation();
  return (
    <div
      role="alert"
      style={{ height, width }}
      className="flex flex-col items-center justify-center gap-2.5 rounded-md border border-dashed border-border bg-muted/20 p-4 text-center text-sm text-muted-foreground"
    >
      <div className="flex items-center gap-2 text-destructive">
        <AlertCircle className="h-4 w-4 shrink-0" aria-hidden="true" />
        <span>{t('common.loadFailed')}</span>
      </div>
      <Button type="button" variant="outline" size="sm" onClick={onRetry} className="gap-1.5">
        <RefreshCw aria-hidden="true" />
        {t('common.retry')}
      </Button>
    </div>
  );
}

interface LazyLoadBoundaryProps<P extends object> {
  loader: ModuleLoader<P>;
  componentProps: P;
  fallback: ReactNode;
  height?: CSSProperties['height'];
  width?: CSSProperties['width'];
}

interface LazyLoadBoundaryState<P extends object> {
  loader: ModuleLoader<P>;
  hasError: boolean;
  retryCount: number;
  LazyComponent: LazyExoticComponent<ComponentType<P>>;
}

export class LazyLoadBoundary<P extends object> extends Component<
  LazyLoadBoundaryProps<P>,
  LazyLoadBoundaryState<P>
> {
  constructor(props: LazyLoadBoundaryProps<P>) {
    super(props);
    this.state = {
      loader: props.loader,
      hasError: false,
      retryCount: 0,
      LazyComponent: getLazyComponent(props.loader),
    };
  }

  static getDerivedStateFromProps<P extends object>(
    props: LazyLoadBoundaryProps<P>,
    state: LazyLoadBoundaryState<P>,
  ): Partial<LazyLoadBoundaryState<P>> | null {
    if (props.loader !== state.loader) {
      return {
        loader: props.loader,
        hasError: false,
        retryCount: 0,
        LazyComponent: getLazyComponent(props.loader),
      };
    }
    return null;
  }

  static getDerivedStateFromError(): { hasError: boolean } {
    return { hasError: true };
  }

  private handleRetry = () => {
    this.setState((prev) => ({
      hasError: false,
      retryCount: prev.retryCount + 1,
      LazyComponent: retryLazyComponent(this.props.loader, prev.LazyComponent),
    }));
  };

  render() {
    const { componentProps, fallback, height, width } = this.props;
    const { hasError, retryCount, LazyComponent } = this.state;

    if (hasError) {
      return <LazyErrorFallback height={height} width={width} onRetry={this.handleRetry} />;
    }

    return (
      <Suspense fallback={fallback}>
        {createElement(LazyComponent, { ...componentProps, key: retryCount })}
      </Suspense>
    );
  }
}
