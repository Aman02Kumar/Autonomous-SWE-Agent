import React, { useEffect, useState } from 'react';
import { X, Sparkles, Bug, FileText, Loader2, DownloadCloud, AlertTriangle } from 'lucide-react';
import { AgentMode, Repository } from '../types';
import { fetchRepoIssues } from '../services/api';

interface GithubIssue {
  number: number;
  title: string;
  body?: string | null;
  simulated?: boolean;
}

interface NewRunModalProps {
  isOpen: boolean;
  onClose: () => void;
  /** Repositories the user has connected. Empty until they add one. */
  repos: Repository[];
  onSubmit: (data: {
    repo_name: string;
    issue_title: string;
    issue_body: string;
    issue_id?: number;
    mode: AgentMode;
    user_prompt?: string;
    repo_url?: string;
    base_branch?: string;
  }) => void;
}

export const NewRunModal: React.FC<NewRunModalProps> = ({
  isOpen,
  onClose,
  repos,
  onSubmit
}) => {
  const [mode, setMode] = useState<AgentMode>('issue_resolution');
  const [repoFullName, setRepoFullName] = useState('');
  const [issueTitle, setIssueTitle] = useState('');
  const [issueBody, setIssueBody] = useState('');
  const [issueNumber, setIssueNumber] = useState<number | undefined>(undefined);

  const [issues, setIssues] = useState<GithubIssue[]>([]);
  const [loadingIssues, setLoadingIssues] = useState(false);
  const [issuesError, setIssuesError] = useState<string | null>(null);

  /** full_name is optional on the API model, so derive it when absent. */
  const fullNameOf = (repo: Repository) => repo.full_name ?? `${repo.owner}/${repo.name}`;

  const selectedRepo = repos.find((r) => fullNameOf(r) === repoFullName) ?? null;

  // Default to the first connected repository once they load.
  useEffect(() => {
    if (!repoFullName && repos.length > 0) {
      setRepoFullName(fullNameOf(repos[0]));
    }
  }, [repos, repoFullName]);

  // Changing repository invalidates any issue picked from the previous one.
  useEffect(() => {
    setIssues([]);
    setIssuesError(null);
    setIssueNumber(undefined);
  }, [repoFullName]);

  if (!isOpen) return null;

  const loadIssues = async () => {
    if (!selectedRepo) return;
    setLoadingIssues(true);
    setIssuesError(null);
    try {
      const fetched = await fetchRepoIssues(selectedRepo.owner, selectedRepo.name);
      setIssues(fetched as GithubIssue[]);
      if (fetched.length === 0) {
        setIssuesError('This repository has no open issues. Describe the task by hand below.');
      }
    } catch (e) {
      setIssuesError(e instanceof Error ? e.message : 'Could not load issues from GitHub.');
    } finally {
      setLoadingIssues(false);
    }
  };

  /** Picking a real issue fills the fields; they stay editable afterwards. */
  const selectIssue = (raw: string) => {
    const number = Number(raw);
    const issue = issues.find((i) => i.number === number);
    if (!issue) {
      setIssueNumber(undefined);
      return;
    }
    setIssueNumber(issue.number);
    setIssueTitle(issue.title);
    setIssueBody(issue.body ?? '');
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedRepo) return;

    onSubmit({
      // The full owner/name: without the owner the backend cannot clone, and
      // treats the run as the bundled demo instead.
      repo_name: fullNameOf(selectedRepo),
      issue_title: issueTitle,
      issue_body: issueBody,
      issue_id: issueNumber,
      mode,
      repo_url: selectedRepo.clone_url,
      base_branch: selectedRepo.default_branch
    });
  };

  const noRepos = repos.length === 0;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 backdrop-blur-sm p-4">
      <div className="bg-slate-900 border border-slate-800 rounded-2xl max-w-xl w-full p-6 shadow-2xl space-y-5 max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between pb-3 border-b border-slate-800">
          <div className="flex items-center space-x-2">
            <Sparkles className="h-5 w-5 text-emerald-400" />
            <h3 className="font-bold text-white text-base">Launch New Autonomous Agent Run</h3>
          </div>
          <button onClick={onClose} className="text-slate-500 hover:text-slate-300" aria-label="Close">
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="grid grid-cols-2 gap-3">
          {/*
           * Mode buttons only set the mode. An earlier version also overwrote
           * the title and body with example text, discarding whatever the user
           * had already typed.
           */}
          <button
            type="button"
            onClick={() => setMode('issue_resolution')}
            className={`p-3 rounded-xl border text-left transition-all ${
              mode === 'issue_resolution'
                ? 'bg-emerald-500/10 border-emerald-500/50 text-white'
                : 'bg-slate-950/60 border-slate-800 text-slate-400 hover:bg-slate-800/40'
            }`}
          >
            <div className="flex items-center space-x-2 font-semibold text-xs mb-1 text-emerald-400">
              <Bug className="h-4 w-4" />
              <span>Mode A: Issue Resolution</span>
            </div>
            <p className="text-[11px] text-slate-400">
              Investigate repo, plan fix, patch code, and verify tests.
            </p>
          </button>

          <button
            type="button"
            onClick={() => setMode('test_generation')}
            className={`p-3 rounded-xl border text-left transition-all ${
              mode === 'test_generation'
                ? 'bg-emerald-500/10 border-emerald-500/50 text-white'
                : 'bg-slate-950/60 border-slate-800 text-slate-400 hover:bg-slate-800/40'
            }`}
          >
            <div className="flex items-center space-x-2 font-semibold text-xs mb-1 text-cyan-400">
              <FileText className="h-4 w-4" />
              <span>Mode B: Test Generation</span>
            </div>
            <p className="text-[11px] text-slate-400">
              Understand units and generate comprehensive test suites.
            </p>
          </button>
        </div>

        {noRepos ? (
          <div className="flex items-start gap-2 rounded-lg border border-amber-500/30 bg-amber-500/10 p-3 text-xs text-amber-300">
            <AlertTriangle className="h-4 w-4 mt-0.5 shrink-0" />
            <span>
              No repositories connected yet. Open the <strong>Repositories</strong> tab and connect
              one, then come back here.
            </span>
          </div>
        ) : (
          <form id="new-run-form" onSubmit={handleSubmit} className="space-y-4 text-xs">
            <div>
              <label htmlFor="repo-select" className="block text-slate-400 font-medium mb-1">
                Target Repository
              </label>
              <select
                id="repo-select"
                value={repoFullName}
                onChange={(e) => setRepoFullName(e.target.value)}
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2.5 text-slate-200 focus:outline-none focus:border-emerald-500"
              >
                {repos.map((repo) => (
                  <option key={repo.id} value={fullNameOf(repo)}>
                    {fullNameOf(repo)}
                    {repo.language ? ` (${repo.language})` : ''}
                    {repo.simulated ? ' — placeholder, not a real repo' : ''}
                  </option>
                ))}
              </select>
              {selectedRepo?.simulated && (
                <p className="mt-1 text-[11px] text-amber-400">
                  This is a built-in placeholder. Connect a real repository to run against your
                  own code.
                </p>
              )}
            </div>

            <div>
              <div className="flex items-center justify-between mb-1">
                <label htmlFor="issue-select" className="block text-slate-400 font-medium">
                  Pick an open GitHub issue (optional)
                </label>
                <button
                  type="button"
                  onClick={loadIssues}
                  disabled={loadingIssues || !selectedRepo}
                  className="flex items-center gap-1.5 text-[11px] font-semibold text-emerald-400 hover:text-emerald-300 disabled:text-slate-600"
                >
                  {loadingIssues ? (
                    <Loader2 className="h-3 w-3 animate-spin" />
                  ) : (
                    <DownloadCloud className="h-3 w-3" />
                  )}
                  {loadingIssues ? 'Loading…' : 'Load issues'}
                </button>
              </div>

              {issues.length > 0 && (
                <select
                  id="issue-select"
                  value={issueNumber ?? ''}
                  onChange={(e) => selectIssue(e.target.value)}
                  className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2.5 text-slate-200 focus:outline-none focus:border-emerald-500"
                >
                  <option value="">— describe the task manually —</option>
                  {issues.map((issue) => (
                    <option key={issue.number} value={issue.number}>
                      #{issue.number} {issue.title}
                      {issue.simulated ? ' (example)' : ''}
                    </option>
                  ))}
                </select>
              )}

              {issuesError && <p className="mt-1 text-[11px] text-amber-400">{issuesError}</p>}
            </div>

            <div>
              <label htmlFor="issue-title" className="block text-slate-400 font-medium mb-1">
                Issue Title / Goal
              </label>
              <input
                id="issue-title"
                type="text"
                required
                value={issueTitle}
                onChange={(e) => setIssueTitle(e.target.value)}
                placeholder="e.g. Login accepts expired tokens"
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2.5 text-slate-200 placeholder:text-slate-600 focus:outline-none focus:border-emerald-500 font-mono"
              />
            </div>

            <div>
              <label htmlFor="issue-body" className="block text-slate-400 font-medium mb-1">
                Issue Description / Specification
              </label>
              <textarea
                id="issue-body"
                rows={4}
                required
                value={issueBody}
                onChange={(e) => setIssueBody(e.target.value)}
                placeholder="What is wrong, how to reproduce it, and what the correct behaviour should be. The more specific, the better the fix."
                className="w-full bg-slate-950 border border-slate-800 rounded-lg p-2.5 text-slate-200 placeholder:text-slate-600 focus:outline-none focus:border-emerald-500 font-mono"
              />
            </div>

          </form>
        )}

        {/*
         * Outside the conditional on purpose: when no repositories are connected
         * the form is not rendered, and a footer inside it left the dialog with
         * no Cancel button at all.
         */}
        <div className="flex items-center justify-end space-x-3 pt-3 border-t border-slate-800">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 rounded-lg font-semibold text-slate-400 hover:text-white"
          >
            Cancel
          </button>
          <button
            type="submit"
            // Linked by id, so the button can live outside the <form> element.
            form="new-run-form"
            disabled={noRepos}
            className="flex items-center space-x-2 bg-gradient-to-r from-emerald-500 to-teal-500 text-slate-950 font-bold px-5 py-2.5 rounded-lg shadow-lg shadow-emerald-500/20 hover:from-emerald-400 hover:to-teal-400 disabled:opacity-40 disabled:cursor-not-allowed disabled:shadow-none"
          >
            <Sparkles className="h-4 w-4" />
            <span>Start Autonomous Run</span>
          </button>
        </div>
      </div>
    </div>
  );
};
