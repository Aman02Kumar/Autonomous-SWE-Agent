import React, { useState } from 'react';
import { Repository } from '../types';
import { GitBranch, Play, Plus, Loader2, AlertCircle, FlaskConical } from 'lucide-react';
import { connectRepo, fetchRepoIssues } from '../services/api';

interface RepositoriesProps {
  repos: Repository[];
  onSelectRepoIssue: (repoName: string, issueTitle: string, issueBody: string) => void;
  onReload?: () => void;
}

interface Issue {
  number: number;
  title: string;
  body?: string;
  simulated?: boolean;
}

export const Repositories: React.FC<RepositoriesProps> = ({
  repos, onSelectRepoIssue, onReload
}) => {
  const [issuesByRepo, setIssuesByRepo] = useState<Record<string, Issue[]>>({});
  const [loadingRepo, setLoadingRepo] = useState<string | null>(null);
  const [newOwner, setNewOwner] = useState('');
  const [newName, setNewName] = useState('');
  const [connecting, setConnecting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const loadIssues = async (repo: Repository) => {
    setLoadingRepo(repo.id);
    setError(null);
    try {
      const issues = await fetchRepoIssues(repo.owner, repo.name);
      setIssuesByRepo((prev) => ({ ...prev, [repo.id]: issues }));
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to load issues');
    } finally {
      setLoadingRepo(null);
    }
  };

  const handleConnect = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newOwner.trim() || !newName.trim()) return;
    setConnecting(true);
    setError(null);
    try {
      await connectRepo(newOwner.trim(), newName.trim());
      setNewOwner('');
      setNewName('');
      onReload?.();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Failed to connect repository');
    } finally {
      setConnecting(false);
    }
  };

  return (
    <div className="space-y-6">
      <div>
        <h2 className="text-xl font-bold text-white">Connected Repositories</h2>
        <p className="text-xs text-slate-400">
          Repositories the agent can open pull requests against
        </p>
      </div>

      <form
        onSubmit={handleConnect}
        className="flex flex-wrap items-center gap-2 rounded-xl border border-slate-800 bg-slate-900 p-4"
      >
        <input
          value={newOwner}
          onChange={(e) => setNewOwner(e.target.value)}
          placeholder="owner"
          className="flex-1 min-w-[120px] rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-xs text-slate-200 placeholder:text-slate-600 focus:border-emerald-500/50 focus:outline-none"
        />
        <span className="text-slate-600">/</span>
        <input
          value={newName}
          onChange={(e) => setNewName(e.target.value)}
          placeholder="repository"
          className="flex-1 min-w-[120px] rounded-lg border border-slate-700 bg-slate-950 px-3 py-2 text-xs text-slate-200 placeholder:text-slate-600 focus:border-emerald-500/50 focus:outline-none"
        />
        <button
          type="submit"
          disabled={connecting}
          className="flex items-center gap-1.5 rounded-lg bg-emerald-500 px-3 py-2 text-xs font-bold text-slate-950 hover:bg-emerald-400 disabled:opacity-50"
        >
          {connecting ? <Loader2 className="h-3.5 w-3.5 animate-spin" /> : <Plus className="h-3.5 w-3.5" />}
          <span>Connect</span>
        </button>
      </form>

      {error && (
        <div className="rounded-lg border border-red-500/40 bg-red-500/10 px-4 py-3 text-xs text-red-300">
          {error}
        </div>
      )}

      <div className="grid grid-cols-1 md:grid-cols-2 gap-5">
        {repos.map((repo) => {
          const issues = issuesByRepo[repo.id];
          return (
            <div
              key={repo.id}
              className="bg-slate-900 border border-slate-800 rounded-xl p-6 shadow-xl space-y-4"
            >
              <div className="flex items-center justify-between">
                <span className="text-xs font-semibold text-emerald-400 bg-emerald-500/10 px-2.5 py-1 rounded border border-emerald-500/20">
                  {repo.language ?? 'unknown'}
                </span>
                {repo.simulated && (
                  <span
                    className="rounded border border-amber-500/40 bg-amber-500/10 px-2 py-0.5 text-[10px] font-semibold text-amber-300"
                    title="Placeholder entry — connect a real repository to replace it."
                  >
                    SIMULATED
                  </span>
                )}
              </div>

              <div>
                <h3 className="text-base font-bold text-white">
                  {repo.full_name ?? `${repo.owner}/${repo.name}`}
                </h3>
                <p className="mt-1 flex items-center gap-1.5 text-xs text-slate-400">
                  <GitBranch className="h-3 w-3" />
                  {repo.default_branch}
                </p>
              </div>

              <div className="pt-3 border-t border-slate-800/80 space-y-3">
                <div className="flex items-center justify-between">
                  <button
                    onClick={() => loadIssues(repo)}
                    disabled={loadingRepo === repo.id}
                    className="flex items-center gap-1.5 text-xs font-semibold text-slate-300 hover:text-white disabled:opacity-50"
                  >
                    {loadingRepo === repo.id ? (
                      <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    ) : (
                      <AlertCircle className="h-3.5 w-3.5 text-amber-400" />
                    )}
                    <span>{issues ? `${issues.length} open issues` : 'Load issues'}</span>
                  </button>

                  <button
                    onClick={() =>
                      onSelectRepoIssue(
                        repo.full_name ?? `${repo.owner}/${repo.name}`,
                        'Generate regression tests',
                        'Add comprehensive unit tests for the most critical untested paths.'
                      )
                    }
                    className="flex items-center gap-1.5 rounded-lg border border-slate-700 px-2.5 py-1.5 text-xs font-semibold text-slate-300 hover:bg-slate-800"
                  >
                    <FlaskConical className="h-3 w-3" />
                    <span>Generate tests</span>
                  </button>
                </div>

                {issues?.map((issue) => (
                  <div
                    key={issue.number}
                    className="flex items-start justify-between gap-3 rounded-lg bg-slate-950 px-3 py-2"
                  >
                    <div className="min-w-0">
                      <p className="truncate text-xs font-medium text-slate-200">
                        #{issue.number} {issue.title}
                      </p>
                    </div>
                    <button
                      onClick={() =>
                        onSelectRepoIssue(
                          repo.full_name ?? `${repo.owner}/${repo.name}`,
                          issue.title,
                          issue.body ?? ''
                        )
                      }
                      className="flex shrink-0 items-center gap-1 rounded-lg bg-emerald-500 px-2.5 py-1 text-[11px] font-bold text-slate-950 hover:bg-emerald-400"
                    >
                      <Play className="h-2.5 w-2.5 fill-slate-950" />
                      <span>Resolve</span>
                    </button>
                  </div>
                ))}
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
