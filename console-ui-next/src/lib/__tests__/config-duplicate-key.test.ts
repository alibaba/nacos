import { describe, expect, it } from 'vitest';

import {
  findDuplicateKeys,
  findDuplicateKeysInJson,
  findDuplicateKeysInProperties,
  findDuplicateKeysInYaml,
  supportsDuplicateKeyCheck,
} from '../config-duplicate-key';

describe('supportsDuplicateKeyCheck', () => {
  it('supports structured key-value formats only', () => {
    expect(supportsDuplicateKeyCheck('properties')).toBe(true);
    expect(supportsDuplicateKeyCheck('yaml')).toBe(true);
    expect(supportsDuplicateKeyCheck('json')).toBe(true);
    expect(supportsDuplicateKeyCheck('text')).toBe(false);
    expect(supportsDuplicateKeyCheck('xml')).toBe(false);
    expect(supportsDuplicateKeyCheck('html')).toBe(false);
    expect(supportsDuplicateKeyCheck('toml')).toBe(false);
  });
});

describe('findDuplicateKeysInProperties', () => {
  it('finds duplicated keys with the equals separator', () => {
    expect(findDuplicateKeysInProperties('a=1\na=2')).toEqual(['a']);
  });

  it('finds duplicated keys with the colon separator', () => {
    expect(findDuplicateKeysInProperties('a:1\na:2')).toEqual(['a']);
  });

  it('finds duplicated keys with the whitespace separator', () => {
    expect(findDuplicateKeysInProperties('a 1\na 2')).toEqual(['a']);
  });

  it('finds duplicated keys with mixed separators', () => {
    expect(findDuplicateKeysInProperties('a=1\na:2')).toEqual(['a']);
  });

  it('reports each duplicated key only once', () => {
    expect(findDuplicateKeysInProperties('a=1\na=2\na=3')).toEqual(['a']);
  });

  it('reports duplicated key-only lines', () => {
    expect(findDuplicateKeysInProperties('enabled\nenabled')).toEqual(['enabled']);
  });

  it('skips blank lines and comments', () => {
    const content = ['# a=commented', '! a=bang-commented', '', 'a=1', '', 'a=2'].join('\n');
    expect(findDuplicateKeysInProperties(content)).toEqual(['a']);
  });

  it('treats escaped keys as equal to their unescaped form', () => {
    expect(findDuplicateKeysInProperties('a\\u003Db=1\na\\=b=2')).toEqual(['a=b']);
  });

  it('does not report continuation lines as keys', () => {
    const content = 'a=one\\\nmore=2\na=3';
    expect(findDuplicateKeysInProperties(content)).toEqual(['a']);
  });

  it('handles windows line endings', () => {
    expect(findDuplicateKeysInProperties('a=1\r\na=2')).toEqual(['a']);
  });

  it('returns an empty array without duplicates', () => {
    expect(findDuplicateKeysInProperties('a=1\nb=2')).toEqual([]);
  });

  it('returns an empty array for empty content', () => {
    expect(findDuplicateKeysInProperties('')).toEqual([]);
  });
});

describe('findDuplicateKeysInJson', () => {
  it('finds duplicated keys on the same object level', () => {
    expect(findDuplicateKeysInJson('{"a":1,"a":2}')).toEqual(['a']);
  });

  it('finds duplicated keys in nested objects', () => {
    expect(findDuplicateKeysInJson('{"a":{"b":1,"b":2},"a":3}')).toEqual(['b', 'a']);
  });

  it('finds duplicated keys inside array items', () => {
    expect(findDuplicateKeysInJson('[{"a":1,"a":2},{"b":3}]')).toEqual(['a']);
  });

  it('is not confused by braces and quotes inside strings', () => {
    expect(findDuplicateKeysInJson('{"a":"{\\"b\\":1}","a":2}')).toEqual(['a']);
  });

  it('is not confused by duplicate-looking keys in different objects', () => {
    expect(findDuplicateKeysInJson('{"a":{"b":1},"b":2}')).toEqual([]);
  });

  it('parses numbers, literals and escape sequences', () => {
    expect(findDuplicateKeysInJson('{"n":null,"t":true,"f":-1.5e3,"a":2,"a":3}')).toEqual(['a']);
  });

  it('compares unescaped key values', () => {
    expect(findDuplicateKeysInJson('{"a\\u0042":1,"aB":2}')).toEqual(['aB']);
  });

  it('returns an empty array without duplicates', () => {
    expect(findDuplicateKeysInJson('{"a":1,"b":[1,2,{"c":true}]}')).toEqual([]);
  });

  it('returns an empty array for invalid JSON', () => {
    expect(findDuplicateKeysInJson('{"a":1,"a":2,}')).toEqual([]);
    expect(findDuplicateKeysInJson('{"a":1')).toEqual([]);
    expect(findDuplicateKeysInJson('{"a":"unterminated}')).toEqual([]);
    expect(findDuplicateKeysInJson('{"a":1} trailing')).toEqual([]);
  });

  it('returns an empty array for empty content', () => {
    expect(findDuplicateKeysInJson('')).toEqual([]);
  });
});

describe('findDuplicateKeysInYaml', () => {
  it('finds all duplicated block mapping keys', () => {
    const content = ['server:', '  port: 1', 'server:', '  port: 2', 'foo: 1', 'foo: 2'].join('\n');
    expect(findDuplicateKeysInYaml(content)).toEqual(['server', 'foo']);
  });

  it('finds duplicated nested keys', () => {
    const content = ['a:', '  b: 1', '  b: 2', 'c:', '  d: 3', 'c:', '  d: 4'].join('\n');
    expect(findDuplicateKeysInYaml(content)).toEqual(['b', 'c']);
  });

  it('strips quotes from duplicated quoted keys', () => {
    expect(findDuplicateKeysInYaml("foo: 1\n'foo': 2")).toEqual(['foo']);
  });

  it('finds duplicated keys in flow mappings', () => {
    expect(findDuplicateKeysInYaml('{a: 1, a: 2, b: 3, b: 4}')).toEqual(['a', 'b']);
  });

  it('keeps colons that are part of plain keys', () => {
    expect(findDuplicateKeysInYaml('a:b: 1\na:b: 2')).toEqual(['a:b']);
  });

  it('returns an empty array without duplicates', () => {
    const content = ['server:', '  port: 8080', 'http://x: 1'].join('\n');
    expect(findDuplicateKeysInYaml(content)).toEqual([]);
  });

  it('returns an empty array for invalid YAML', () => {
    expect(findDuplicateKeysInYaml('foo: [1, 2')).toEqual([]);
  });

  it('still reports duplicates found before a syntax error', () => {
    expect(findDuplicateKeysInYaml('a: 1\na: 2\nb: [1')).toEqual(['a']);
  });

  it('finds duplicated keys in mappings nested in sequences', () => {
    expect(findDuplicateKeysInYaml('- a: 1\n  a: 2')).toEqual(['a']);
  });

  it('does not report keys of sibling mappings as duplicates', () => {
    expect(findDuplicateKeysInYaml('- a: 1\n- a: 2')).toEqual([]);
  });

  it('returns an empty array for empty content', () => {
    expect(findDuplicateKeysInYaml('')).toEqual([]);
  });
});

describe('findDuplicateKeys', () => {
  it('dispatches to the detector matching the configuration type', () => {
    expect(findDuplicateKeys('a=1\na=2', 'properties')).toEqual(['a']);
    expect(findDuplicateKeys('a: 1\na: 2', 'yaml')).toEqual(['a']);
    expect(findDuplicateKeys('{"a":1,"a":2}', 'json')).toEqual(['a']);
  });

  it('skips types without duplicate key semantics', () => {
    expect(findDuplicateKeys('a=1\na=2', 'text')).toEqual([]);
    expect(findDuplicateKeys('a=1\na=2', 'xml')).toEqual([]);
    expect(findDuplicateKeys('a=1\na=2', 'toml')).toEqual([]);
  });

  it('skips empty content', () => {
    expect(findDuplicateKeys('', 'yaml')).toEqual([]);
  });
});
