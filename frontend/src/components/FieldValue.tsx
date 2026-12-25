import { useId } from 'react';
import type { CatalogField } from '../api/types';

/**
 * A field's value in the control its catalog type calls for. The UI is read-only, so the controls are disabled or
 * read-only: they show what the output holds, in the shape a reviewer will later edit. `value` is undefined when the
 * field has none (unknown, conflict, missing).
 */
interface Props {
  field: CatalogField;
  value: unknown;
}

function asStrings(value: unknown): string[] | null {
  return Array.isArray(value) && value.every((v) => typeof v === 'string') ? value : null;
}

function displayText(value: unknown): string {
  if (value === undefined || value === null) return '';
  return typeof value === 'string' ? value : JSON.stringify(value);
}

/** Options for coded fields, plus any value the catalog does not list, so the output is never hidden. */
function Options({ field, selected, multiple }: { field: CatalogField; selected: string[]; multiple: boolean }) {
  const name = useId();
  const options = field.options ?? [];
  const unlisted = selected.filter((s) => !options.some((o) => o.code === s));
  return (
    <fieldset className="options" disabled>
      <legend className="visually-hidden">
        {field.label} ({multiple ? 'choose any' : 'choose one'})
      </legend>
      {options.map((o) => (
        <label key={o.code} className={`option${selected.includes(o.code) ? ' is-chosen' : ''}`}>
          <input
            type={multiple ? 'checkbox' : 'radio'}
            name={name}
            value={o.code}
            checked={selected.includes(o.code)}
            readOnly
          />
          {o.label}
        </label>
      ))}
      {unlisted.map((s) => (
        <span key={s} className="option is-chosen is-unlisted">
          {s} <span className="hint">(not a catalog option)</span>
        </span>
      ))}
    </fieldset>
  );
}

export function FieldValue({ field, value }: Props) {
  const label = `${field.label} value`;
  switch (field.type) {
    case 'coded': {
      const selected = value === undefined ? [] : [displayText(value)];
      return <Options field={field} selected={selected} multiple={false} />;
    }
    case 'coded_multi':
      return <Options field={field} selected={asStrings(value) ?? (value === undefined ? [] : [displayText(value)])} multiple />;
    case 'date': {
      const text = displayText(value);
      const isDate = /^\d{4}-\d{2}-\d{2}$/.test(text);
      return (
        <span className="value-line">
          <input
            type="date"
            className="value-input"
            aria-label={label}
            value={isDate ? text : ''}
            readOnly
          />
          {text !== '' && !isDate && <span className="value-text">{text}</span>}
        </span>
      );
    }
    case 'string_list': {
      const items = asStrings(value);
      if (value === undefined) return <span className="value-empty">No value</span>;
      if (items === null) return <span className="value-text">{displayText(value)}</span>;
      return (
        <ul className="value-list" aria-label={label}>
          {items.map((item, i) => (
            <li key={`${i}-${item}`}>{item}</li>
          ))}
        </ul>
      );
    }
    case 'integer':
    case 'number':
    case 'string':
      return value === undefined ? (
        <span className="value-empty">No value</span>
      ) : (
        <span className="value-text" aria-label={label}>
          {displayText(value)}
        </span>
      );
  }
}
