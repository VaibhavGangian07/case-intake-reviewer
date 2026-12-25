import { describe, expect, it } from 'vitest';
import { isTypingTarget, SHORTCUTS, shortcutFor } from './shortcuts';

function key(k: string, target: EventTarget | null = document.body, mods: Partial<Record<'ctrlKey' | 'metaKey' | 'altKey' | 'isComposing', boolean>> = {}) {
  return { key: k, ctrlKey: false, metaKey: false, altKey: false, target, ...mods };
}

function element<K extends keyof HTMLElementTagNameMap>(tag: K, attrs: Record<string, string> = {}) {
  const el = document.createElement(tag);
  Object.entries(attrs).forEach(([k, v]) => el.setAttribute(k, v));
  return el;
}

describe('isTypingTarget', () => {
  it('is true for text entry, selects and editable content', () => {
    expect(isTypingTarget(element('input'))).toBe(true);
    expect(isTypingTarget(element('input', { type: 'date' }))).toBe(true);
    expect(isTypingTarget(element('input', { type: 'number' }))).toBe(true);
    expect(isTypingTarget(element('textarea'))).toBe(true);
    expect(isTypingTarget(element('select'))).toBe(true);
    const editable = element('div', { contenteditable: 'true' });
    const inside = element('span');
    editable.appendChild(inside);
    expect(isTypingTarget(inside)).toBe(true);
  });

  it('is false for buttons, checkboxes, radios and plain content', () => {
    expect(isTypingTarget(element('input', { type: 'checkbox' }))).toBe(false);
    expect(isTypingTarget(element('input', { type: 'radio' }))).toBe(false);
    expect(isTypingTarget(element('button'))).toBe(false);
    expect(isTypingTarget(element('div', { contenteditable: 'false' }))).toBe(false);
    expect(isTypingTarget(document.body)).toBe(false);
    expect(isTypingTarget(null)).toBe(false);
  });
});

describe('shortcutFor', () => {
  it('maps every listed key to its action, and nothing else', () => {
    SHORTCUTS.forEach((s) => s.keys.forEach((k) => expect(shortcutFor(key(k))).toBe(s.action)));
    expect(shortcutFor(key('x'))).toBeNull();
    expect(shortcutFor(key('J'))).toBeNull();
  });

  it('ignores keys with a modifier, while composing, and while typing', () => {
    expect(shortcutFor(key('j', document.body, { ctrlKey: true }))).toBeNull();
    expect(shortcutFor(key('j', document.body, { metaKey: true }))).toBeNull();
    expect(shortcutFor(key('j', document.body, { altKey: true }))).toBeNull();
    expect(shortcutFor(key('j', document.body, { isComposing: true }))).toBeNull();
    expect(shortcutFor(key('j', element('input')))).toBeNull();
    expect(shortcutFor(key('j', element('input', { type: 'checkbox' })))).toBe('nextField');
  });

  it('has no key twice', () => {
    const keys = SHORTCUTS.flatMap((s) => s.keys);
    expect(new Set(keys).size).toBe(keys.length);
  });
});
