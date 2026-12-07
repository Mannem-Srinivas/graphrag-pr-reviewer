import type { ReactNode } from 'react';
import type { ChatCitation } from '../../api/types';
import { CITATION_PATTERN, isVerified, parseCitation, type CitationRef } from './citations';

interface Props {
  text: string;
  citations?: ChatCitation[];
  linkFor: (citation: CitationRef) => string | null;
}

/**
 * Renders the small Markdown subset the model uses (fenced code, inline code, bold) without an HTML
 * renderer, so model output can never inject markup. `path/File.java:line` references become links;
 * citations the server could not match to retrieved code are flagged.
 */
export function MessageContent({ text, citations, linkFor }: Props) {
  const parts = text.split(/```/);
  return (
    <div className="space-y-2 text-sm leading-relaxed">
      {parts.map((part, i) =>
        i % 2 === 1 ? (
          <pre key={i} className="overflow-x-auto rounded-md bg-slate-900 p-3 font-mono text-xs text-slate-100">
            {part.replace(/^[a-zA-Z]*\n/, '')}
          </pre>
        ) : (
          <Paragraphs key={i} text={part} citations={citations} linkFor={linkFor} />
        ),
      )}
    </div>
  );
}

function Paragraphs({ text, citations, linkFor }: Props) {
  return (
    <>
      {text
        .split(/\n{2,}/)
        .filter((p) => p.trim())
        .map((paragraph, i) => (
          <p key={i} className="whitespace-pre-wrap">
            {inline(paragraph, citations, linkFor)}
          </p>
        ))}
    </>
  );
}

function inline(text: string, citations: ChatCitation[] | undefined, linkFor: Props['linkFor']): ReactNode[] {
  const nodes: ReactNode[] = [];
  text.split(/(`[^`\n]+`|\*\*[^*\n]+\*\*)/).forEach((segment, i) => {
    if (segment.startsWith('`') && segment.endsWith('`') && segment.length > 2) {
      const code = segment.slice(1, -1);
      const ref = parseCitation(code);
      nodes.push(
        ref ? (
          <Citation key={i} ref_={ref} citations={citations} linkFor={linkFor} />
        ) : (
          <code key={i} className="rounded bg-slate-100 px-1 py-0.5 font-mono text-[0.85em]">
            {code}
          </code>
        ),
      );
    } else if (segment.startsWith('**') && segment.endsWith('**') && segment.length > 4) {
      nodes.push(<strong key={i}>{segment.slice(2, -2)}</strong>);
    } else {
      nodes.push(...plainWithCitations(segment, i, citations, linkFor));
    }
  });
  return nodes;
}

function plainWithCitations(text: string, key: number, citations: ChatCitation[] | undefined, linkFor: Props['linkFor']) {
  const out: ReactNode[] = [];
  let last = 0;
  for (const match of text.matchAll(CITATION_PATTERN)) {
    const index = match.index ?? 0;
    if (index > last) out.push(text.slice(last, index));
    const ref = parseCitation(match[0]);
    out.push(ref ? <Citation key={`${key}-${index}`} ref_={ref} citations={citations} linkFor={linkFor} /> : match[0]);
    last = index + match[0].length;
  }
  if (last < text.length) out.push(text.slice(last));
  return out;
}

function Citation({ ref_, citations, linkFor }: { ref_: CitationRef; citations?: ChatCitation[]; linkFor: Props['linkFor'] }) {
  const verified = isVerified(ref_, citations);
  const label = `${ref_.filePath}:${ref_.startLine}${ref_.endLine > ref_.startLine ? `-${ref_.endLine}` : ''}`;
  const href = linkFor(ref_);
  const style =
    verified === false
      ? 'bg-amber-50 text-amber-800 ring-amber-300 decoration-dotted'
      : 'bg-indigo-50 text-indigo-700 ring-indigo-200';
  const title = verified === false ? 'Not found in the retrieved code; verify manually' : 'Open on GitHub';
  return href ? (
    <a href={href} target="_blank" rel="noreferrer" title={title} className={`rounded px-1 py-0.5 font-mono text-[0.85em] ring-1 ring-inset underline-offset-2 hover:underline ${style}`}>
      {label}
      {verified === false && ' ⚠'}
    </a>
  ) : (
    <code className={`rounded px-1 py-0.5 font-mono text-[0.85em] ring-1 ring-inset ${style}`}>{label}</code>
  );
}
