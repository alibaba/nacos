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

import type { VisibilityAuthorizationRequest } from '@/api/auth';

export type VisibilityAction = VisibilityAuthorizationRequest['action'];

export type VisibilityOperation = 'grant' | 'revoke';

export function getVisibilityErrorMessage(error: unknown): string {
  const response = (error as { response?: { data?: { data?: unknown; message?: unknown } } })
    ?.response;
  const detail = response?.data?.data;
  if (typeof detail === 'string' && detail.trim()) {
    return detail;
  }
  const message = response?.data?.message;
  if (typeof message === 'string' && message.trim()) {
    return message;
  }
  if (error instanceof Error && error.message.trim()) {
    return error.message;
  }
  return '';
}

export function buildVisibilityRequest(
  namespaceId: string,
  resourceType: string,
  resourceName: string,
  username: string,
  action: VisibilityAction,
): VisibilityAuthorizationRequest {
  return {
    namespaceId,
    resourceType,
    resourceName,
    username: username.trim(),
    action,
  };
}

export interface SubmitVisibilityActionOptions {
  namespaceId: string;
  resourceType: string;
  resourceName: string;
  username: string;
  action: VisibilityAction;
  operation: VisibilityOperation;
  grant: (request: VisibilityAuthorizationRequest) => Promise<unknown>;
  revoke: (request: VisibilityAuthorizationRequest) => Promise<unknown>;
  onSuccess?: () => void | Promise<void>;
  onClose: () => void;
  onError: (message: string) => void;
  usernameRequiredMessage: string;
  failureMessage: string;
}

export async function submitVisibilityAction(
  options: SubmitVisibilityActionOptions,
): Promise<boolean> {
  if (!options.username.trim()) {
    options.onError(options.usernameRequiredMessage);
    return false;
  }

  try {
    const request = buildVisibilityRequest(
      options.namespaceId,
      options.resourceType,
      options.resourceName,
      options.username,
      options.action,
    );
    if (options.operation === 'grant') {
      await options.grant(request);
    } else {
      await options.revoke(request);
    }
    await options.onSuccess?.();
    options.onClose();
    return true;
  } catch (error) {
    options.onError(getVisibilityErrorMessage(error) || options.failureMessage);
    return false;
  }
}
