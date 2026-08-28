import React from 'react';
import { AgentRun } from '../types';
import { Play, Clock, ArrowRight, Bug, FileText } from 'lucide-react';

interface DashboardProps {
  runs: AgentRun[];
  onSelectRun: (run: AgentRun) => void;
  onOpenNewRun: () => void;
  /** Signed out while sign-in is possible: the list is hidden, not empty. */
  signedOut?: boolean;
}

export const Dashboard: React.FC<DashboardProps> = ({
  runs,
  onSelectRun,
  onOpenNewRun,
  signedOut = false
}) => {
  return (
    <div className="space-y-8">
      {/* Hero Welcome Banner */}
      <div className="relative overflow-hidden rounded-2xl bg-gradient-to-r from-slate-900 via-slate-900 to-slate-950 border border-slate-800 p-8 shadow-2xl">
        <div className="relative z-10 max-w-3xl space-y-4">
          <div className="inline-flex items-center space-x-2 px-3 py-1 rounded-full bg-emerald-500/10 border border-emerald-500/20 text-emerald-400 text-xs font-semibold">
            <span className="h-2 w-2 rounded-full bg-emerald-400 animate-ping" />
            <span>Autonomous SWE Agent v1.0 Active</span>
          </div>
          <h1 className="text-3xl sm:text-4xl font-extrabold text-white tracking-tight">
            Autonomous Issue Resolution & Test Engineering
          </h1>
          <p className="text-slate-400 text-sm sm:text-base leading-relaxed">
            Feed any GitHub Issue or test request. The agent plans, investigates repository AST symbols, 
            generates surgical code patches, executes isolated Docker test suites, self-heals regressions, 
            and awaits your human approval.
          </p>
          <div className="pt-2 flex items-center space-x-4">
            <button
              onClick={onOpenNewRun}
              className="bg-emerald-500 hover:bg-emerald-400 text-slate-950 font-bold px-6 py-3 rounded-xl text-sm shadow-xl shadow-emerald-500/25 flex items-center space-x-2 transition-all transform active:scale-95"
            >
              <Play className="h-4 w-4 fill-slate-950" />
              {/*
               * Says "New", not "Start": this opens the setup dialog. Only the
               * dialog's own button actually starts a run, and reusing that label
               * here made two different actions look identical.
               */}
              <span>New Agent Run</span>
            </button>
          </div>
        </div>
      </div>

      {/* Runs History Table */}
      <div className="space-y-4">
        <div className="flex items-center justify-between">
          <div>
            <h2 className="text-lg font-bold text-white">Agent Execution History</h2>
            <p className="text-xs text-slate-400">All autonomous workflows and pull requests</p>
          </div>
        </div>

        {runs.length === 0 ? (
          <div className="text-center py-16 bg-slate-900/40 rounded-2xl border border-slate-800">
            <Clock className="h-10 w-10 text-slate-600 mx-auto mb-3" />
            {signedOut ? (
              <>
                <p className="text-slate-300 font-semibold text-sm">Your runs are hidden</p>
                <p className="text-xs text-slate-500 mt-1">
                  Sign in with GitHub to see your run history.
                </p>
              </>
            ) : (
              <>
                <p className="text-slate-300 font-semibold text-sm">No agent runs executed yet</p>
                <p className="text-xs text-slate-500 mt-1">
                  Click "New Agent Run" above to set up your first one.
                </p>
              </>
            )}
          </div>
        ) : (
          <div className="grid grid-cols-1 gap-4">
            {runs.map((run) => (
              <div
                key={run.id}
                onClick={() => onSelectRun(run)}
                className="bg-slate-900/80 hover:bg-slate-900 border border-slate-800 hover:border-slate-700 rounded-xl p-5 shadow-lg transition-all cursor-pointer group"
              >
                <div className="flex items-center justify-between">
                  <div className="flex items-start space-x-4">
                    <div className="h-10 w-10 rounded-xl bg-slate-800 flex items-center justify-center shrink-0">
                      {run.mode === 'issue_resolution' ? (
                        <Bug className="h-5 w-5 text-emerald-400" />
                      ) : (
                        <FileText className="h-5 w-5 text-cyan-400" />
                      )}
                    </div>
                    <div>
                      <div className="flex items-center space-x-2">
                        <span className="font-mono text-xs text-slate-500">{run.id}</span>
                        <span className="text-slate-600">•</span>
                        <span className="text-xs font-semibold text-slate-400">{run.repo_name || 'demo-project'}</span>
                        <span className={`text-[10px] px-2 py-0.5 rounded-full font-semibold uppercase border ${
                          run.status === 'completed' 
                            ? 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20'
                            : run.status === 'running'
                            ? 'bg-amber-500/10 text-amber-400 border-amber-500/20'
                            : 'bg-cyan-500/10 text-cyan-400 border-cyan-500/20'
                        }`}>
                          {run.status.replace('_', ' ')}
                        </span>
                      </div>
                      <h3 className="font-semibold text-white text-base mt-1 group-hover:text-emerald-400 transition-colors">
                        {run.issue_title}
                      </h3>
                      <p className="text-xs text-slate-400 line-clamp-1 mt-0.5">
                        {run.plan_json?.problem_summary || run.issue_body}
                      </p>
                    </div>
                  </div>

                  <div className="flex items-center space-x-4 text-xs">
                    {run.pr_url && (
                      <span className="hidden sm:inline-flex items-center space-x-1 text-emerald-400 bg-emerald-500/10 px-2.5 py-1 rounded-lg border border-emerald-500/20 font-mono">
                        <span>PR #{run.pr_number || 31}</span>
                      </span>
                    )}
                    <ArrowRight className="h-5 w-5 text-slate-600 group-hover:text-emerald-400 group-hover:translate-x-1 transition-all" />
                  </div>
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  );
};
