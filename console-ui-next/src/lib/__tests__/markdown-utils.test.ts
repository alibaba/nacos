import { describe, expect, it } from 'vitest';

import {
  hasNonFrontmatterMarkdownBody,
  parseFrontmatter,
  prepareSkillMarkdownPreview,
  stripFrontmatter,
  updateFrontmatterField,
} from '../markdown-utils';

describe('prepareSkillMarkdownPreview', () => {
  it('converts equals title blocks to markdown headings', () => {
    const source = [
      '你必须严格遵循以下流程：',
      '==========================',
      '1. 问题本质（What）',
      '==========================',
      '用一句话描述这个问题的真实目标',
    ].join('\n');

    expect(prepareSkillMarkdownPreview(source)).toBe([
      '你必须严格遵循以下流程：',
      '## 1. 问题本质（What）',
      '用一句话描述这个问题的真实目标',
    ].join('\n'));
  });

  it('escapes a leftover standalone equals divider', () => {
    const source = [
      '你必须严格遵循以下流程：',
      '==========================',
    ].join('\n');

    expect(prepareSkillMarkdownPreview(source)).toBe([
      '你必须严格遵循以下流程：',
      '\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=',
    ].join('\n'));
  });

  it('keeps equals lines inside fenced code blocks unchanged', () => {
    const source = [
      '```text',
      '==========================',
      '```',
      '==========================',
    ].join('\n');

    expect(prepareSkillMarkdownPreview(source)).toBe([
      '```text',
      '==========================',
      '```',
      '\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=\\=',
    ].join('\n'));
  });
});

describe('stripFrontmatter / hasNonFrontmatterMarkdownBody', () => {
  it('does not end frontmatter at --- inside a quoted description', () => {
    const md = '---\nname: demo-skill\ndescription: "Split on ---"\n---\n';
    expect(stripFrontmatter(md)).toBe('');
    expect(hasNonFrontmatterMarkdownBody(md)).toBe(false);
  });

  it('still detects a body after frontmatter containing --- in a value', () => {
    const md = '---\nname: demo-skill\ndescription: "Split on ---"\n---\nDo the thing.\n';
    expect(stripFrontmatter(md)).toBe('Do the thing.\n');
    expect(hasNonFrontmatterMarkdownBody(md)).toBe(true);
  });

  it('handles CRLF, empty frontmatter and a closing delimiter at EOF', () => {
    expect(hasNonFrontmatterMarkdownBody('---\r\nname: demo\r\n---\r\n')).toBe(false);
    expect(stripFrontmatter('---\n---\nBody\n')).toBe('Body\n');
    expect(hasNonFrontmatterMarkdownBody('---\nname: demo\n---')).toBe(false);
  });

  it('leaves markdown without a closing delimiter line unchanged', () => {
    expect(stripFrontmatter('# Title\n---\ntext\n')).toBe('# Title\n---\ntext\n');
    expect(stripFrontmatter('---\nname: demo\n')).toBe('---\nname: demo\n');
  });
});

describe('parseFrontmatter / updateFrontmatterField', () => {
  it('parses values containing --- and updates a field in place', () => {
    const md = '---\nname: demo-skill\ndescription: "Split on ---"\n---\nBody\n';
    expect(parseFrontmatter(md)).toEqual({
      name: 'demo-skill',
      description: 'Split on ---',
    });
    expect(updateFrontmatterField(md, 'name', 'renamed')).toBe(
      '---\nname: renamed\ndescription: "Split on ---"\n---\nBody\n',
    );
  });

  it('handles empty frontmatter', () => {
    expect(parseFrontmatter('---\n---\nBody\n')).toEqual({});
    expect(updateFrontmatterField('---\n---\nBody\n', 'name', 'demo')).toBe(
      '---\nname: demo\n---\nBody\n',
    );
  });

  it('stops at the first delimiter line for empty frontmatter before a Setext heading', () => {
    const md = '---\n---\nTitle\n---\n';
    expect(stripFrontmatter(md)).toBe('Title\n---\n');
    expect(hasNonFrontmatterMarkdownBody(md)).toBe(true);
    expect(parseFrontmatter(md)).toEqual({});
    expect(updateFrontmatterField(md, 'name', 'demo')).toBe(
      '---\nname: demo\n---\nTitle\n---\n',
    );
  });
});
