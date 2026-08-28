import React, { useState, useEffect, useRef } from 'react';
import { AgentRun } from '../types';
import { AgentTimeline } from '../components/AgentTimeline';
import { PlanViewer } from '../components/PlanViewer';
import { DiffViewer } from '../components/DiffViewer';
import { TestConsole } from '../components/TestConsole';
import { ReviewCard } from '../components/ReviewCard';
import { ApprovalModal } from '../components/ApprovalModal';
import {
  ArrowLeft, GitPullRequest, ExternalLink, RefreshCw, CheckCircle2,
  Wifi, WifiOff, AlertTriangle, StopCircle
} from 'lucide-react';
import { approveRun, cancelRun } from '../services/api';
import { RunBadgeRow } from '../components/RunBadges';
import { subscribeToRun, ConnectionState } from '../services/websocket';

interface RunDetailProps {
  run: AgentRun;
  onBack: () => void;
  onRefresh: () => void;
}

export const RunDetail: React.FC<RunDetailProps> = ({ run, onBack, onRefresh }) => {
  const [activeTab, setActiveTab] = useState<'plan' | 'diff' | 'tests' | 'review'>('diff');
  const [isApprovalOpen, setIsApprovalOpen] = useState(false);
  const [isApproving, setIsApproving] = useState(false);
  const [cancelNotice, setCancelNotice] = useState<string | null>(null);
  const [approvalError, setApprovalError] = useState<string | null>(null);
  const [connection, setConnection] = useState<ConnectionState>('connecting');

  // Keep the latest onRefresh without re-opening the socket on every render.
  const refreshRef = useRef(onRefresh);
  refreshRef.current = onRefresh;

  useEffect(() => {
    const unsubscribe = subscribeToRun(
      run.id,
      () => refreshRef.current(),
      setConnection
    );
    return unsubscribe;
  }, [run.id]);

  const handleApprove = async () => {
    try {
      setIsApproving(true);
      setApprovalError(null);
      const result = await approveRun(run.id);
      setIsApprovalOpen(false);
      // A simulated PR reports success but creates nothing; say so plainly.
      if (result.error) setApprovalError(result.error);
      onRefresh();
    } catch (e) {
      setApprovalError(e instanceof Error ? e.message : 'Approval failed');
    } finally {
      setIsApproving(false);
    }
  };

  const handleCancel = async () => {
    try {
      setApprovalError(null);
      const result = await cancelRun(run.id);
      setCancelNotice(result.message);
      onRefresh();
    } catch (e) {
      setApprovalError(e instanceof Error ? e.message : 'Could not cancel the run');
    }
  };

  const isSimulatedPr = Boolean(run.pr_url?.includes('simulated=1'));
  // Only a run that is still going can be stopped. awaiting_approval is already
  // paused, and everything else has finished.
  const canCancel = ['pending', 'queued', 'running'].includes(run.status);
  const noticeBanner = cancelNotice && (
    <div className="rounded-lg border border-amber-500/30 bg-amber-500/10 px-4 py-2 text-xs text-amber-300">
      {cancelNotice}
    </div>
  );

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4 pb-4 border-b border-slate-800">
        <div className="flex items-center space-x-3">
          <button
            onClick={onBack}
            className="p-2 rounded-lg bg-slate-900 border border-slate-800 text-slate-400 hover:text-white"
          >
            <ArrowLeft className="h-4 w-4" />
          </button>
          <div>
            <div className="flex items-center space-x-2">
              <span className="font-mono text-xs text-slate-500">{run.id}</span>
              <span className="text-slate-600">•</span>
              <span className="text-xs text-slate-400">{run.repo_name ?? 'unknown repo'}</span>
            </div>
            <h1 className="text-xl font-bold text-white">{run.issue_title}</h1>
            {/* Status, reasoning provenance, sandbox and verification, together. */}
            <div className="mt-2">
              <RunBadgeRow run={run} />
            </div>
          </div>
        </div>

        <div className="flex items-center space-x-3">
          <span
            className="flex items-center gap-1 text-[11px] text-slate-500"
            title={`Live updates: ${connection}`}
          >
            {connection === 'open' ? (
              <><Wifi className="h-3 w-3 text-emerald-400" /> live</>
            ) : (
              <><WifiOff className="h-3 w-3 text-amber-400" /> {connection}</>
            )}
          </span>

          {run.status === 'awaiting_approval' && !run.human_approved && (
            <button
              onClick={() => setIsApprovalOpen(true)}
              className="bg-emerald-500 hover:bg-emerald-400 text-slate-950 font-bold px-4 py-2 rounded-lg text-xs flex items-center space-x-2 shadow-lg shadow-emerald-500/20"
            >
              <CheckCircle2 className="h-4 w-4" />
              <span>Review &amp; Approve Draft PR</span>
            </button>
          )}

          {run.pr_url && (
            <a
              href={run.pr_url}
              target="_blank"
              rel="noreferrer"
              className="bg-purple-500/20 border border-purple-500/40 text-purple-300 font-semibold px-4 py-2 rounded-lg text-xs flex items-center space-x-2"
            >
              <GitPullRequest className="h-4 w-4" />
              <span>
                {isSimulatedPr
                  ? 'Simulated PR (none created)'
                  : `Draft PR #${run.pr_number}`}
              </span>
              <ExternalLink className="h-3 w-3" />
            </a>
          )}

          <button
            onClick={onRefresh}
            className="p-2 rounded-lg bg-slate-900 border border-slate-800 text-slate-400 hover:text-white"
            title="Refresh"
          >
            <RefreshCw className="h-4 w-4" />
          </button>

          {canCancel && (
            <button
              onClick={handleCancel}
              className="flex items-center space-x-2 rounded-lg border border-red-500/40 bg-red-500/10 px-3 py-2 text-xs font-semibold text-red-300 hover:bg-red-500/20 transition-colors"
              title="Stop this run after the current step finishes"
            >
              <StopCircle className="h-4 w-4" />
              <span>Stop run</span>
            </button>
          )}
        </div>
      </div>

      {noticeBanner}

      {(approvalError || run.error) && (
        <div className="flex items-start gap-2 rounded-lg border border-red-500/40 bg-red-500/10 px-4 py-3 text-xs text-red-300">
          <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" />
          <span>{approvalError ?? run.error}</span>
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        <div className="lg:col-span-4">
          <AgentTimeline run={run} />
        </div>

        <div className="lg:col-span-8 space-y-4">
          <div className="flex items-center space-x-2 border-b border-slate-800 pb-2">
            {([
              ['diff', 'Code Changes & Diff'],
              ['plan', 'Plan & Root Cause'],
              ['tests', 'Test Logs & Sandbox'],
              ['review', 'Security & Quality Review']
            ] as const).map(([key, label]) => (
              <button
                key={key}
                onClick={() => setActiveTab(key)}
                className={`px-3.5 py-1.5 rounded-lg text-xs font-semibold transition-colors ${
                  activeTab === key
                    ? 'bg-emerald-500/10 text-emerald-400 border border-emerald-500/30'
                    : 'text-slate-400 hover:text-white'
                }`}
              >
                {label}
              </button>
            ))}
          </div>

          <div>
            {activeTab === 'diff' && <DiffViewer diff={run.git_diff} />}
            {activeTab === 'plan' && <PlanViewer plan={run.plan_json} analysis={run.analysis_json} />}
            {activeTab === 'tests' && <TestConsole testResults={run.test_results_json} logs={run.logs_json} />}
            {activeTab === 'review' && <ReviewCard review={run.review_json} />}
          </div>
        </div>
      </div>

      <ApprovalModal
        run={run}
        isOpen={isApprovalOpen}
        isApproving={isApproving}
        onClose={() => setIsApprovalOpen(false)}
        onApprove={handleApprove}
      />
    </div>
  );
};
