/**
 * Best-effort detection of duplicate keys in configuration content.
 *
 * Nacos stores configuration content as plain text, so a `properties`, `yaml` or `json`
 * configuration with duplicate keys is accepted as-is. Most client-side parsers keep only
 * the last value for a duplicated key, which easily leads to unexpected runtime behavior.
 * The console uses these helpers to warn users before publishing such content; the warning
 * never blocks the publish itself.
 *
 * All detectors are best-effort: on any parse failure they return the duplicates collected
 * so far (usually an empty list) instead of reporting syntax errors.
 */
import { isMap, isSeq, parseDocument, type Node } from 'yaml';

import type { ConfigType } from '@/types/config';

/** How many duplicate keys the warning dialog shows before collapsing the rest. */
export const MAX_VISIBLE_DUPLICATE_KEYS = 10;

const DUPLICATE_KEY_CHECK_TYPES: ReadonlySet<ConfigType> = new Set(['properties', 'yaml', 'json']);

/**
 * Returns true when duplicate key detection is supported for the given configuration type.
 */
export function supportsDuplicateKeyCheck(type: ConfigType): boolean {
    return DUPLICATE_KEY_CHECK_TYPES.has(type);
}

/**
 * Finds duplicated keys in the given configuration content. Returns an empty array for
 * types without duplicate key semantics or when the content cannot be parsed.
 */
export function findDuplicateKeys(content: string, type: ConfigType): string[] {
    if (!content || !supportsDuplicateKeyCheck(type)) {
        return [];
    }
    switch (type) {
        case 'properties':
            return findDuplicateKeysInProperties(content);
        case 'yaml':
            return findDuplicateKeysInYaml(content);
        case 'json':
            return findDuplicateKeysInJson(content);
        default:
            return [];
    }
}

/** Returns the number of odd-length runs of trailing backslashes (0 when even). */
function hasOddTrailingBackslashes(text: string): boolean {
    let count = 0;
    for (let i = text.length - 1; i >= 0 && text[i] === '\\'; i--) {
        count++;
    }
    return count % 2 === 1;
}

/** Best-effort decoding of Java properties escapes inside a key. */
function unescapePropertiesKey(key: string): string {
    let result = '';
    for (let i = 0; i < key.length; i++) {
        const ch = key[i];
        if (ch !== '\\' || i + 1 >= key.length) {
            result += ch;
            continue;
        }
        const escaped = key[++i];
        switch (escaped) {
            case 't':
                result += '\t';
                break;
            case 'n':
                result += '\n';
                break;
            case 'r':
                result += '\r';
                break;
            case 'f':
                result += '\f';
                break;
            case 'u': {
                const hex = key.slice(i + 1, i + 5);
                const codePoint = Number.parseInt(hex, 16);
                result += /^[0-9a-fA-F]{4}$/.test(hex) && !Number.isNaN(codePoint)
                    ? String.fromCharCode(codePoint)
                    : escaped;
                i += 4;
                break;
            }
            default:
                // `\\`, `\:`, `\=` etc. decode to the escaped character itself.
                result += escaped;
        }
    }
    return result;
}

/**
 * Finds duplicated keys in Java properties content. Supports `=` / `:` / whitespace
 * separators, comment and blank lines, escaped keys and backslash line continuation.
 */
export function findDuplicateKeysInProperties(content: string): string[] {
    const seen = new Set<string>();
    const duplicateKeys = new Set<string>();
    let continuation = false;
    for (const rawLine of content.split(/\r\n|\r|\n/)) {
        const line = rawLine.trim();
        if (continuation) {
            continuation = line.length > 0 && hasOddTrailingBackslashes(line);
            continue;
        }
        if (!line || line.startsWith('#') || line.startsWith('!')) {
            continue;
        }
        let separator = -1;
        for (let i = 0; i < line.length; i++) {
            const ch = line[i];
            if (ch === '\\') {
                i++;
                continue;
            }
            if (ch === '=' || ch === ':' || ch === ' ' || ch === '\t') {
                separator = i;
                break;
            }
        }
        let key: string;
        let valueStart: number;
        if (separator === -1) {
            key = unescapePropertiesKey(line);
            valueStart = line.length;
        } else {
            key = unescapePropertiesKey(line.slice(0, separator).trim());
            let j = separator;
            if (line[j] === ' ' || line[j] === '\t') {
                while (j < line.length && (line[j] === ' ' || line[j] === '\t')) {
                    j++;
                }
                if (j < line.length && (line[j] === '=' || line[j] === ':')) {
                    j++;
                }
            } else {
                j++;
            }
            while (j < line.length && (line[j] === ' ' || line[j] === '\t')) {
                j++;
            }
            valueStart = j;
        }
        if (seen.has(key)) {
            duplicateKeys.add(key);
        }
        seen.add(key);
        const value = line.slice(valueStart);
        continuation = value.length > 0 && hasOddTrailingBackslashes(value);
    }
    return Array.from(duplicateKeys);
}

/**
 * Finds duplicated keys in YAML content by walking the parsed document with duplicate
 * checking disabled, so every repeated mapping key (nested mappings included) is observed.
 */
export function findDuplicateKeysInYaml(content: string): string[] {
    const duplicateKeys = new Set<string>();
    let document;
    try {
        document = parseDocument(content, { uniqueKeys: false });
    } catch {
        return [];
    }
    const visit = (node: unknown): void => {
        if (isMap(node)) {
            const seen = new Set<string>();
            for (const pair of node.items) {
                const key = String((pair.key as Node).toJSON());
                if (seen.has(key)) {
                    duplicateKeys.add(key);
                }
                seen.add(key);
                if (pair.value) {
                    visit(pair.value);
                }
            }
        } else if (isSeq(node)) {
            for (const item of node.items) {
                visit(item);
            }
        }
    };
    if (document.contents) {
        visit(document.contents);
    }
    return Array.from(duplicateKeys);
}

/**
 * Finds duplicated keys in JSON content with a strict scanner. Native JSON.parse collapses
 * duplicate keys before any hook can observe them, so a small parser is required.
 */
export function findDuplicateKeysInJson(content: string): string[] {
    const duplicateKeys = new Set<string>();
    let index = 0;

    const skipWhitespace = () => {
        while (index < content.length) {
            const ch = content[index];
            if (ch !== ' ' && ch !== '\t' && ch !== '\n' && ch !== '\r') {
                break;
            }
            index++;
        }
    };

    const parseString = (): string | null => {
        if (content[index] !== '"') {
            return null;
        }
        index++;
        let result = '';
        while (index < content.length) {
            const ch = content[index];
            if (ch === '"') {
                index++;
                return result;
            }
            if (ch === '\\') {
                index++;
                const escaped = content[index];
                switch (escaped) {
                    case '"':
                    case '\\':
                    case '/':
                        result += escaped;
                        break;
                    case 'b':
                        result += '\b';
                        break;
                    case 'f':
                        result += '\f';
                        break;
                    case 'n':
                        result += '\n';
                        break;
                    case 'r':
                        result += '\r';
                        break;
                    case 't':
                        result += '\t';
                        break;
                    case 'u': {
                        const hex = content.slice(index + 1, index + 5);
                        if (!/^[0-9a-fA-F]{4}$/.test(hex)) {
                            return null;
                        }
                        result += String.fromCharCode(Number.parseInt(hex, 16));
                        index += 4;
                        break;
                    }
                    default:
                        return null;
                }
                index++;
            } else {
                if (ch.charCodeAt(0) < 0x20) {
                    return null;
                }
                result += ch;
                index++;
            }
        }
        return null;
    };

    const parseLiteral = (word: string): boolean => {
        if (content.startsWith(word, index)) {
            index += word.length;
            return true;
        }
        return false;
    };

    const parseNumber = (): boolean => {
        if (content[index] === '-') {
            index++;
        }
        if (content[index] === '0') {
            index++;
        } else {
            if (index >= content.length || content[index] < '1' || content[index] > '9') {
                return false;
            }
            while (index < content.length && content[index] >= '0' && content[index] <= '9') {
                index++;
            }
        }
        if (content[index] === '.') {
            index++;
            if (index >= content.length || content[index] < '0' || content[index] > '9') {
                return false;
            }
            while (index < content.length && content[index] >= '0' && content[index] <= '9') {
                index++;
            }
        }
        if (content[index] === 'e' || content[index] === 'E') {
            index++;
            if (content[index] === '+' || content[index] === '-') {
                index++;
            }
            if (index >= content.length || content[index] < '0' || content[index] > '9') {
                return false;
            }
            while (index < content.length && content[index] >= '0' && content[index] <= '9') {
                index++;
            }
        }
        return true;
    };

    const parseObject = (): boolean => {
        index++;
        const seen = new Set<string>();
        skipWhitespace();
        if (content[index] === '}') {
            index++;
            return true;
        }
        while (true) {
            skipWhitespace();
            if (content[index] !== '"') {
                return false;
            }
            const key = parseString();
            if (key === null) {
                return false;
            }
            skipWhitespace();
            if (content[index] !== ':') {
                return false;
            }
            index++;
            skipWhitespace();
            if (!parseValue()) {
                return false;
            }
            if (seen.has(key)) {
                duplicateKeys.add(key);
            }
            seen.add(key);
            skipWhitespace();
            if (content[index] === ',') {
                index++;
                continue;
            }
            if (content[index] === '}') {
                index++;
                return true;
            }
            return false;
        }
    };

    const parseArray = (): boolean => {
        index++;
        skipWhitespace();
        if (content[index] === ']') {
            index++;
            return true;
        }
        while (true) {
            skipWhitespace();
            if (!parseValue()) {
                return false;
            }
            skipWhitespace();
            if (content[index] === ',') {
                index++;
                continue;
            }
            if (content[index] === ']') {
                index++;
                return true;
            }
            return false;
        }
    };

    const parseValue = (): boolean => {
        skipWhitespace();
        const ch = content[index];
        if (ch === undefined) {
            return false;
        }
        if (ch === '{') {
            return parseObject();
        }
        if (ch === '[') {
            return parseArray();
        }
        if (ch === '"') {
            return parseString() !== null;
        }
        if (ch === '-' || (ch >= '0' && ch <= '9')) {
            return parseNumber();
        }
        if (ch === 't') {
            return parseLiteral('true');
        }
        if (ch === 'f') {
            return parseLiteral('false');
        }
        if (ch === 'n') {
            return parseLiteral('null');
        }
        return false;
    };

    try {
        if (!parseValue()) {
            return [];
        }
        skipWhitespace();
        return index === content.length ? Array.from(duplicateKeys) : [];
    } catch {
        return [];
    }
}
