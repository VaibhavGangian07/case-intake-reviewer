/**
 * The selected document and case, kept in the URL hash (#<document id>/case-2) so that a reload, a shared link and the back
 * button keep the reviewer's place. Cases are numbered from 1, in output order.
 */
export interface Selection {
  documentId: string | null;
  caseNumber: number;
}

const CASE = /^case-([1-9]\d*)$/;

export function parseHash(hash: string): Selection {
  const [rawId, rawCase] = hash.replace(/^#\/?/, '').split('/');
  let documentId: string | null = null;
  try {
    documentId = rawId ? decodeURIComponent(rawId) : null;
  } catch {
    documentId = null;
  }
  const match = rawCase === undefined ? null : CASE.exec(rawCase);
  return { documentId, caseNumber: match ? Number(match[1]) : 1 };
}

export function formatHash({ documentId, caseNumber }: Selection): string {
  if (documentId === null) return '';
  const id = encodeURIComponent(documentId);
  return caseNumber > 1 ? `#${id}/case-${caseNumber}` : `#${id}`;
}
