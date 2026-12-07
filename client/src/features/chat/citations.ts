import type { ChatCitation } from '../../api/types';

/** Same pattern as the server's CitationExtractor. */
export const CITATION_PATTERN = /([A-Za-z0-9_$./-]+\.java):(\d+)(?:-(\d+))?/g;

export interface CitationRef {
  filePath: string;
  startLine: number;
  endLine: number;
}

export function parseCitation(text: string): CitationRef | null {
  const match = new RegExp(`^${CITATION_PATTERN.source}$`).exec(text.trim());
  if (!match) return null;
  const start = Number(match[2]);
  return { filePath: match[1]!, startLine: start, endLine: match[3] ? Math.max(start, Number(match[3])) : start };
}

/** Looks up the server's verdict for a citation; unknown while the answer is still streaming. */
export function isVerified(ref: CitationRef, citations: ChatCitation[] | undefined): boolean | undefined {
  if (!citations) return undefined;
  return citations.find(
    (c) => c.filePath === ref.filePath && c.startLine === ref.startLine && c.endLine === ref.endLine,
  )?.verified;
}

/** GitHub blob URL for a citation, pinned to the indexed commit when known. */
export function githubUrl(repoUrl: string, ref: string, citation: CitationRef, sourcePaths: string[]): string {
  const fullPath = sourcePaths.find((p) => p === citation.filePath || p.endsWith(`/${citation.filePath}`)) ?? citation.filePath;
  const lines = citation.endLine > citation.startLine ? `L${citation.startLine}-L${citation.endLine}` : `L${citation.startLine}`;
  return `${repoUrl}/blob/${ref}/${fullPath}#${lines}`;
}
