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

/**
 * Runtime polyfill for dependency code (e.g. Monaco Editor) that calls
 * Array.prototype.at, which is unavailable before Chromium 92.
 * Keep this module import-only (side effect); main entry loads it first.
 */
if (typeof Array.prototype.at !== 'function') {
  Object.defineProperty(Array.prototype, 'at', {
    configurable: true,
    writable: true,
    value<T>(this: ArrayLike<T>, index: number): T | undefined {
      const length = this.length;
      let relativeIndex = Math.trunc(Number(index)) || 0;
      if (relativeIndex < 0) {
        relativeIndex += length;
      }
      if (relativeIndex < 0 || relativeIndex >= length) {
        return undefined;
      }
      return this[relativeIndex];
    },
  });
}
