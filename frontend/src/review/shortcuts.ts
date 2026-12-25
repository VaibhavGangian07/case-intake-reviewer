/** Single-key shortcuts of the case review screen. */
export type ShortcutAction =
  | 'nextField'
  | 'previousField'
  | 'nextQuote'
  | 'previousQuote'
  | 'nextCase'
  | 'previousCase'
  | 'clearSelection'
  | 'toggleHelp';

export interface Shortcut {
  /** KeyboardEvent.key values. */
  keys: string[];
  action: ShortcutAction;
  description: string;
}

/** In the order the help lists them. */
export const SHORTCUTS: Shortcut[] = [
  { keys: ['j'], action: 'nextField', description: 'Next field' },
  { keys: ['k'], action: 'previousField', description: 'Previous field' },
  { keys: [']'], action: 'nextQuote', description: 'Next quote of the field' },
  { keys: ['['], action: 'previousQuote', description: 'Previous quote of the field' },
  { keys: ['.'], action: 'nextCase', description: 'Next case' },
  { keys: [','], action: 'previousCase', description: 'Previous case' },
  { keys: ['Escape'], action: 'clearSelection', description: 'Clear the selection' },
  { keys: ['?'], action: 'toggleHelp', description: 'Show or hide this list' },
];

/** Input types that take typed text; checkboxes, radios and buttons do not, so shortcuts work while they have focus. */
const TEXT_INPUTS = new Set([
  'text', 'search', 'email', 'url', 'tel', 'password', 'number', 'date', 'datetime-local', 'month', 'time', 'week',
]);

/** Whether keys typed at this element belong to it: text entry, a select, or editable content. */
export function isTypingTarget(target: EventTarget | null): boolean {
  if (!(target instanceof Element)) return false;
  if (target instanceof HTMLInputElement) return TEXT_INPUTS.has(target.type);
  if (target instanceof HTMLTextAreaElement || target instanceof HTMLSelectElement) return true;
  return target.closest('[contenteditable]:not([contenteditable="false"])') !== null;
}

interface KeyLike {
  key: string;
  ctrlKey: boolean;
  metaKey: boolean;
  altKey: boolean;
  isComposing?: boolean;
  target: EventTarget | null;
}

/**
 * The shortcut a key press means, or null. Keys with Ctrl, Meta or Alt are the browser's and the system's; keys
 * typed into a text field, during input composition, are the field's.
 */
export function shortcutFor(e: KeyLike): ShortcutAction | null {
  if (e.ctrlKey || e.metaKey || e.altKey || e.isComposing) return null;
  if (isTypingTarget(e.target)) return null;
  return SHORTCUTS.find((s) => s.keys.includes(e.key))?.action ?? null;
}
