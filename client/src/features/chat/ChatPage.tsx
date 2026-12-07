import { Bot, MessageSquarePlus, MessagesSquare, Send, Square, Trash2, User } from 'lucide-react';
import { useCallback, useEffect, useMemo, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { useConversationMessages, useConversations, useDeleteConversation, useRepositories } from '../../api/queries';
import type { ChatSource, Repository } from '../../api/types';
import { Card, EmptyState, ErrorBanner, Spinner } from '../../components/Feedback';
import { PageHeader } from '../../components/Layout';
import { navigate } from '../../router';
import { githubUrl, type CitationRef } from './citations';
import { MessageContent } from './MessageContent';
import { useChatStream, type Turn } from './useChatStream';

export function ChatPage({ conversationId }: { conversationId?: string }) {
  const repositories = useRepositories();
  const indexed = useMemo(() => repositories.data?.filter((r) => r.graph.methods > 0) ?? [], [repositories.data]);
  const conversations = useConversations();
  const current = conversations.data?.find((c) => c.id === conversationId);
  const [selectedRepo, setSelectedRepo] = useState<string>('');
  const repoId = current?.repositoryId ?? (selectedRepo || indexed[0]?.id || '');
  const repo = repositories.data?.find((r) => r.id === repoId);

  // A conversation id this page creates itself must not reset the turns that are still on screen.
  const ownConversation = useRef<string | undefined>(undefined);
  const onCreated = useCallback((id: string) => {
    ownConversation.current = id;
    navigate({ page: 'chat', conversationId: id });
  }, []);
  const chat = useChatStream(onCreated);
  const { reset } = chat;
  useEffect(() => {
    if (conversationId !== ownConversation.current) {
      reset();
      ownConversation.current = conversationId;
    }
  }, [conversationId, reset]);

  const history = useConversationMessages(conversationId && chat.turns.length === 0 ? conversationId : null);
  const deleteConversation = useDeleteConversation();

  if (repositories.isPending) return <Spinner />;

  return (
    <>
      <PageHeader title="Codebase Chat" description="Ask about an indexed repository. Answers cite file:line from retrieved code." />
      {repositories.isError && <ErrorBanner error={repositories.error} />}
      {indexed.length === 0 && !repositories.isError ? (
        <EmptyState icon={<MessagesSquare className="size-8" />} title="No indexed repository yet">
          Index a repository first; chat answers only from code in the graph.
        </EmptyState>
      ) : (
        <div className="grid gap-4 lg:grid-cols-[16rem_1fr]">
          <Card className="flex flex-col gap-3 p-3 lg:max-h-[75vh]">
            <select
              aria-label="Repository"
              value={repoId}
              disabled={Boolean(current)}
              onChange={(e) => setSelectedRepo(e.target.value)}
              className="rounded-lg border border-slate-300 px-2 py-1.5 text-sm"
            >
              {indexed.map((r) => (
                <option key={r.id} value={r.id}>
                  {r.owner}/{r.name}
                </option>
              ))}
            </select>
            <button
              onClick={() => navigate({ page: 'chat' })}
              className="inline-flex items-center justify-center gap-2 rounded-lg border border-slate-300 px-3 py-1.5 text-sm font-medium hover:bg-slate-50"
            >
              <MessageSquarePlus className="size-4" /> New conversation
            </button>
            <ul className="-mx-1 flex-1 space-y-0.5 overflow-y-auto">
              {conversations.data?.map((c) => (
                <li key={c.id} className="group flex items-center">
                  <a
                    href={`#/chat/${c.id}`}
                    className={`min-w-0 flex-1 truncate rounded-md px-2 py-1.5 text-sm ${
                      c.id === conversationId ? 'bg-indigo-50 font-medium text-indigo-700' : 'text-slate-600 hover:bg-slate-100'
                    }`}
                    title={`${c.title} (${c.repositoryId})`}
                  >
                    {c.title}
                  </a>
                  <button
                    aria-label={`Delete conversation ${c.title}`}
                    onClick={() =>
                      deleteConversation.mutate(c.id, {
                        onSuccess: () => c.id === conversationId && navigate({ page: 'chat' }),
                      })
                    }
                    className="invisible rounded p-1 text-slate-400 hover:text-red-600 group-hover:visible"
                  >
                    <Trash2 className="size-3.5" />
                  </button>
                </li>
              ))}
            </ul>
          </Card>

          <Card className="flex min-h-[60vh] flex-col">
            <div className="flex-1 space-y-5 overflow-y-auto p-4 lg:max-h-[65vh]">
              {history.isPending && conversationId && chat.turns.length === 0 && <Spinner label="Loading conversation…" />}
              {history.data?.map((m, i) => (
                <Bubble key={`h${i}`} role={m.role}>
                  {m.role === 'user' ? <p className="whitespace-pre-wrap text-sm">{m.content}</p> : <Answer text={m.content} repo={repo} sources={[]} />}
                </Bubble>
              ))}
              {chat.turns.map((turn, i) => (
                <TurnView key={i} turn={turn} repo={repo} />
              ))}
              {!conversationId && chat.turns.length === 0 && (
                <p className="text-sm text-slate-500">
                  Try: “Where is the order total calculated?” or “What calls the payment gateway?”
                </p>
              )}
            </div>
            <Composer
              disabled={!repoId}
              streaming={chat.streaming}
              onStop={chat.stop}
              onSend={(q) => chat.send(repoId, conversationId, q)}
            />
          </Card>
        </div>
      )}
    </>
  );
}

function TurnView({ turn, repo }: { turn: Turn; repo?: Repository }) {
  return (
    <>
      <Bubble role="user">
        <p className="whitespace-pre-wrap text-sm">{turn.question}</p>
      </Bubble>
      <Bubble role="assistant">
        {turn.answer ? (
          <Answer text={turn.answer} repo={repo} sources={turn.sources} citations={turn.citations} />
        ) : (
          turn.streaming && <p className="animate-pulse text-sm text-slate-400">Retrieving code and thinking…</p>
        )}
        {turn.error && (
          <div className="mt-2">
            <ErrorBanner error={new Error(turn.error)} />
          </div>
        )}
        {turn.sources.length > 0 && <Sources sources={turn.sources} repo={repo} />}
      </Bubble>
    </>
  );
}

function Answer({ text, repo, sources, citations }: { text: string; repo?: Repository; sources: ChatSource[]; citations?: Turn['citations'] }) {
  const paths = sources.map((s) => s.filePath);
  const linkFor = (c: CitationRef) =>
    repo ? githubUrl(repo.url, repo.lastCommitSha ?? repo.defaultBranch ?? 'HEAD', c, paths) : null;
  return <MessageContent text={text} citations={citations} linkFor={linkFor} />;
}

function Sources({ sources, repo }: { sources: ChatSource[]; repo?: Repository }) {
  return (
    <details className="mt-3 text-xs text-slate-500">
      <summary className="cursor-pointer select-none">{sources.length} retrieved sources</summary>
      <ol className="mt-2 space-y-1">
        {sources.map((s) => (
          <li key={s.index} className="flex flex-wrap gap-x-2">
            <span className="font-mono text-slate-400">[{s.index}]</span>
            {repo ? (
              <a
                className="font-mono text-indigo-600 hover:underline"
                target="_blank"
                rel="noreferrer"
                href={githubUrl(repo.url, repo.lastCommitSha ?? repo.defaultBranch ?? 'HEAD', s, [])}
              >
                {s.filePath}:{s.startLine}-{s.endLine}
              </a>
            ) : (
              <span className="font-mono">{s.filePath}:{s.startLine}-{s.endLine}</span>
            )}
            <span className="truncate">{s.name}</span>
            <span className="rounded bg-slate-100 px-1">{s.via}{s.score !== null ? ` ${s.score.toFixed(2)}` : ''}</span>
          </li>
        ))}
      </ol>
    </details>
  );
}

function Bubble({ role, children }: { role: 'user' | 'assistant'; children: ReactNode }) {
  const user = role === 'user';
  return (
    <div className={`flex gap-3 ${user ? 'flex-row-reverse' : ''}`}>
      <div className={`flex size-7 shrink-0 items-center justify-center rounded-full ${user ? 'bg-slate-200' : 'bg-indigo-600 text-white'}`}>
        {user ? <User className="size-4" /> : <Bot className="size-4" />}
      </div>
      <div className={`min-w-0 max-w-[85%] rounded-xl px-4 py-3 ${user ? 'bg-slate-100' : 'border border-slate-200 bg-white'}`}>{children}</div>
    </div>
  );
}

function Composer({ disabled, streaming, onSend, onStop }: { disabled: boolean; streaming: boolean; onSend: (q: string) => void; onStop: () => void }) {
  const [text, setText] = useState('');
  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (!text.trim() || streaming) return;
    onSend(text.trim());
    setText('');
  };
  return (
    <form onSubmit={submit} className="flex items-end gap-2 border-t border-slate-200 p-3">
      <textarea
        aria-label="Question"
        rows={2}
        value={text}
        disabled={disabled}
        onChange={(e) => setText(e.target.value)}
        onKeyDown={(e) => {
          if (e.key === 'Enter' && !e.shiftKey) submit(e);
        }}
        placeholder="Ask about the code… (Enter to send, Shift+Enter for a new line)"
        className="flex-1 resize-none rounded-lg border border-slate-300 px-3 py-2 text-sm outline-none focus:border-indigo-500 focus:ring-2 focus:ring-indigo-100"
      />
      {streaming ? (
        <button type="button" onClick={onStop} className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 px-3 py-2 text-sm">
          <Square className="size-4" /> Stop
        </button>
      ) : (
        <button
          type="submit"
          disabled={disabled || !text.trim()}
          className="inline-flex items-center gap-1.5 rounded-lg bg-indigo-600 px-3 py-2 text-sm font-semibold text-white disabled:opacity-50"
        >
          <Send className="size-4" /> Send
        </button>
      )}
    </form>
  );
}
