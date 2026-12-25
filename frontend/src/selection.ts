/**
 * The selected document and case, kept in the URL hash (#<document id>/case-2) so that a reload, a shared link and the back
 * button keep the reviewer's place. Cases are numbered from 1, in output order. A duplicate group is #duplicates:1:
 * document ids never contain a colon, so it cannot be taken for one.
 */
export interface Selection {
  documentId: string | null;
  caseNumber: number;
  /** A duplicate group, numbered from 1; when set, no document is selected. */
  duplicateGroup?: number | null;
}

const CASE = /^case-([1-9]\d*)$/;
const DUPLICATES = /^duplicates:([1-9]\d*)$/;

export function parseHash(hash: string): Selection {
  const raw = hash.replace(/^#\/?/, '');
  const group = DUPLICATES.exec(raw);
  if (group) return { documentId: null, caseNumber: 1, duplicateGroup: Number(group[1]) };
  const [rawId, rawCase] = raw.split('/');
  let documentId: string | null = null;
  try {
    documentId = rawId ? decodeURIComponent(rawId) : null;
  } catch {
    documentId = null;
  }
  const match = rawCase === undefined ? null : CASE.exec(rawCase);
  return { documentId, caseNumber: match ? Number(match[1]) : 1 };
}

export function formatHash({ documentId, caseNumber, duplicateGroup }: Selection): string {
  if (duplicateGroup) return `#duplicates:${duplicateGroup}`;
  if (documentId === null) return '';
  const id = encodeURIComponent(documentId);
  return caseNumber > 1 ? `#${id}/case-${caseNumber}` : `#${id}`;
}
