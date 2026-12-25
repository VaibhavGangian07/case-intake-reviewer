import { cleanup, fireEvent, render, screen, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { App } from './App';
import type { DocumentDetail, DocumentSummary } from './api/types';
import { checkDocumentDetail, checkDocumentList, UnexpectedDataError } from './api/validate';
import { details, mockApi, summaries } from './test/fixtures';

beforeEach(() => {
  window.location.hash = '';
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

/** Like the stretch S03: it exists only as a PDF, so the pipeline flagged it and wrote no cases. */
const pdfOnly: DocumentDetail = {
  ...details.T03,
  id: 'T09',
  title: 'T09.pdf',
  stretch: true,
  text_available: false,
  source_file: 'T09.pdf',
  text: null,
  output: { document_id: 'T09', catalog_version: '9.9', flags: ['unsupported_format'], cases: [] },
  output_status: 'valid',
  output_problems: [],
  recording: null,
};

const pdfOnlySummary: DocumentSummary = {
  id: 'T09',
  title: 'T09.pdf',
  stretch: true,
  text_available: false,
  source_file: 'T09.pdf',
  case_count: 0,
  flags: ['unsupported_format'],
  output_status: 'valid',
  run_status: 'ok',
  recording_usable: false,
  drift: false,
};

function open() {
  mockApi({ '/api/documents': [...summaries, pdfOnlySummary], '/api/documents/T09': pdfOnly });
  render(<App />);
}

describe('a document without a text version', () => {
  it('is listed with its file name and flag, without a recording warning', async () => {
    open();
    const link = await screen.findByRole('link', { name: /T09/ });
    expect(within(link).getByText('T09.pdf')).toBeTruthy();
    expect(within(link).getByText('unsupported format')).toBeTruthy();
    expect(within(link).queryByText('recording not usable')).toBeNull();
  });

  it('says why there is no text and nothing to review, and shows no text pane or fields', async () => {
    open();
    fireEvent.click(await screen.findByRole('link', { name: /T09/ }));
    expect(await screen.findByText('No text to review')).toBeTruthy();
    expect(screen.getByText(/T09 exists only as T09\.pdf, which this pipeline cannot read/)).toBeTruthy();
    expect(screen.queryByRole('region', { name: 'Document text' })).toBeNull();
    expect(screen.queryByRole('tablist', { name: 'Cases' })).toBeNull();
    // Nothing claims a replay problem: the document was never sent to the model.
    expect(screen.queryByText(/cannot be replayed/)).toBeNull();
    expect(screen.getByText('none: not sent to the model')).toBeTruthy();
    expect(screen.queryByText('Model')).toBeNull();
  });

  it('is checked: text is null exactly when there is no text version', () => {
    expect(checkDocumentDetail(structuredClone(pdfOnly))).toBeTruthy();
    expect(checkDocumentList([pdfOnlySummary])).toBeTruthy();
    expect(() => checkDocumentDetail({ ...structuredClone(pdfOnly), text: 'invented text' })).toThrow(UnexpectedDataError);
    expect(() => checkDocumentDetail({ ...structuredClone(details.T02), text: null })).toThrow(/text/);
  });
});
