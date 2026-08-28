import React from 'react';
import { GitPullRequest, Check, AlertTriangle, Loader2 } from 'lucide-react';
import { AgentRun } from '../types';

interface ApprovalModalProps {
  run: AgentRun;
  isOpen: boolean;
  isApproving?: boolean;
  onClose: () => void;
  onApprove: () => void;
}

export const ApprovalModal: React.FC<ApprovalModalProps> = ({
  run, isOpen, isApproving = false, onClose, onApprove
}) => {
  if (!isOpen) return null;

  const latestTest = run.test_results_json?.[run.test_results_json.length - 1];
  const review = run.review_json;

  // The modal used to state unconditionally that tests passed and review was
  // approved. Report what actually happened instead.
  const blockers: string[] = [];
  if (!latestTest) {
    blockers.push('No tests were executed for this run.');
  } else if (!latestTest.passed) {
    blockers.push(
      `Tests are still failing: ${latestTest.failed_tests}/${latestTest.total_tests} failed.`
    );
  }
  if (!review) {
    blockers.push('No automated review was produced.');
  } else if (!review.approved) {
    blockers.push(`Review did NOT approve (risk: ${review.risk_assessment}). ${review.summary}`);
  }
  if (run.llm_mode === 'mock') {
    blockers.push('This run used scripted placeholders, not model reasoning.');
  }
  if (latestTest?.sandbox_mode === 'local') {
    blockers.push('Tests ran on this host without sandbox isolation.');
  }

  const clean = blockers.length === 0;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 backdrop-blur-sm p-4">
      <div className="bg-slate-900 border border-slate-700 rounded-2xl max-w-lg w-full p-6 shadow-2xl space-y-5">
        <div className="flex items-center space-x-3 text-emerald-400">
          <div className="h-10 w-10 rounded-xl bg-emerald-500/20 flex items-center justify-center border border-emerald-500/40">
            <GitPullRequest className="h-6 w-6" />
          </div>
          <div>
            <h3 className="font-bold text-lg text-white">Human Approval Gate</h3>
            <p className="text-xs text-slate-400">Signoff before opening a GitHub pull request</p>
          </div>
        </div>

        <div className="bg-slate-950 p-4 rounded-xl border border-slate-800 text-xs space-y-2">
          <p className="text-slate-400">
            <strong className="text-slate-200">Repository:</strong> {run.repo_name ?? 'unknown'}
          </p>
          <p className="text-slate-400">
            <strong className="text-slate-200">Issue:</strong> {run.issue_title}
          </p>
          <p className="text-slate-400">
            <strong className="text-slate-200">Merging:</strong>{' '}
            <code className="text-emerald-400">{run.working_branch}</code> →{' '}
            <code className="text-emerald-400">{run.base_branch}</code>
          </p>
          <p className="text-slate-400">
            <strong className="text-slate-200">Tests:</strong>{' '}
            {latestTest
              ? `${latestTest.passed_tests}/${latestTest.total_tests} passed (${latestTest.framework}, ${latestTest.sandbox_mode} sandbox)`
              : 'not executed'}
          </p>
          <p className="text-slate-400">
            <strong className="text-slate-200">Review:</strong>{' '}
            {review
              ? `${review.approved ? 'approved' : 'NOT approved'} · score ${review.quality_score}/10 · risk ${review.risk_assessment}`
              : 'none'}
          </p>
        </div>

        {clean ? (
          <p className="text-xs text-emerald-400 font-semibold">
            ✓ Tests passed and the automated review approved these changes.
          </p>
        ) : (
          <div className="rounded-lg border border-amber-500/40 bg-amber-500/10 p-3 space-y-1.5">
            <p className="flex items-center gap-1.5 text-xs font-semibold text-amber-300">
              <AlertTriangle className="h-3.5 w-3.5" />
              Approve with caution
            </p>
            <ul className="space-y-1">
              {blockers.map((b) => (
                <li key={b} className="text-[11px] leading-relaxed text-amber-200/90">• {b}</li>
              ))}
            </ul>
          </div>
        )}

        <p className="text-xs text-slate-400 leading-relaxed">
          Approving commits the working branch, pushes it, and opens a{' '}
          <strong>draft pull request</strong>. Without a configured GitHub token
          the pull request is simulated and nothing is created.
        </p>

        <div className="flex items-center justify-end space-x-3 pt-2">
          <button
            onClick={onClose}
            disabled={isApproving}
            className="px-4 py-2 rounded-lg text-xs font-semibold text-slate-400 hover:text-white hover:bg-slate-800 transition-colors disabled:opacity-50"
          >
            Cancel
          </button>
          <button
            onClick={onApprove}
            disabled={isApproving}
            className={`flex items-center space-x-2 font-bold px-5 py-2.5 rounded-lg text-xs shadow-lg transition-all active:scale-95 disabled:opacity-60 ${
              clean
                ? 'bg-emerald-500 hover:bg-emerald-400 text-slate-950 shadow-emerald-500/20'
                : 'bg-amber-500 hover:bg-amber-400 text-slate-950 shadow-amber-500/20'
            }`}
          >
            {isApproving ? <Loader2 className="h-4 w-4 animate-spin" /> : <Check className="h-4 w-4" />}
            <span>{isApproving ? 'Creating pull request…' : 'Approve & Create Draft PR'}</span>
          </button>
        </div>
      </div>
    </div>
  );
};
