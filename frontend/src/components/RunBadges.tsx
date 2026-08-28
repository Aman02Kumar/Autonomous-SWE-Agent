import React from 'react';
import {
  AlertTriangle,
  Box,
  BrainCircuit,
  CheckCircle2,
  Clock,
  HelpCircle,
  Loader2,
  ShieldAlert,
  XCircle
} from 'lucide-react';
import { AgentRun, LlmMode, RunStatus, TestResult } from '../types';

/**
 * Badges that make a run's honesty visible.
 *
 * The backend distinguishes real reasoning from scripted placeholders, and an
 * isolated sandbox from a bare host process. Rendering every run identically
 * would hide exactly the states a reviewer most needs to see.
 */

const chip = 'inline-flex items-center gap-1.5 px-2 py-0.5 rounded-full text-[11px] font-semibold border';

export const StatusBadge: React.FC<{ status: RunStatus | string }> = ({ status }) => {
  const styles: Record<string, { cls: string; icon: React.ReactNode; label: string }> = {
    pending: {
      cls: 'bg-slate-500/10 text-slate-400 border-slate-500/30',
      icon: <Clock className="h-3 w-3" />,
      label: 'Pending'
    },
    queued: {
      cls: 'bg-sky-500/10 text-sky-400 border-sky-500/30',
      icon: <Clock className="h-3 w-3" />,
      label: 'Queued'
    },
    running: {
      cls: 'bg-cyan-500/10 text-cyan-400 border-cyan-500/30',
      icon: <Loader2 className="h-3 w-3 animate-spin" />,
      label: 'Running'
    },
    awaiting_approval: {
      cls: 'bg-amber-500/10 text-amber-400 border-amber-500/30',
      icon: <AlertTriangle className="h-3 w-3" />,
      label: 'Awaiting approval'
    },
    completed: {
      cls: 'bg-emerald-500/10 text-emerald-400 border-emerald-500/30',
      icon: <CheckCircle2 className="h-3 w-3" />,
      label: 'Completed'
    },
    failed: {
      cls: 'bg-red-500/10 text-red-400 border-red-500/30',
      icon: <XCircle className="h-3 w-3" />,
      label: 'Failed'
    },
    rejected: {
      cls: 'bg-red-500/10 text-red-400 border-red-500/30',
      icon: <XCircle className="h-3 w-3" />,
      label: 'Rejected'
    },
    cancelled: {
      cls: 'bg-slate-500/10 text-slate-400 border-slate-500/30',
      icon: <XCircle className="h-3 w-3" />,
      label: 'Cancelled'
    }
  };

  const style = styles[status] ?? styles.pending;
  return (
    <span className={`${chip} ${style.cls}`} data-testid="status-badge">
      {style.icon}
      {style.label}
    </span>
  );
};

/**
 * Reasoning provenance.
 *
 * `degraded` gets its own loud treatment: a key was configured, so the run looks
 * legitimate, but the model was unreachable and fixtures stood in.
 */
export const ReasoningBadge: React.FC<{ mode: LlmMode | string | undefined }> = ({ mode }) => {
  if (mode === 'live') {
    return (
      <span
        className={`${chip} bg-emerald-500/10 text-emerald-400 border-emerald-500/30`}
        title="Real model inference."
        data-testid="reasoning-badge"
      >
        <BrainCircuit className="h-3 w-3" />
        Real reasoning
      </span>
    );
  }

  if (mode === 'degraded') {
    return (
      <span
        className={`${chip} bg-red-500/10 text-red-300 border-red-500/40`}
        title="The model could not be reached, so scripted placeholders were used. This output is NOT real reasoning."
        data-testid="reasoning-badge"
      >
        <ShieldAlert className="h-3 w-3" />
        Degraded — not real reasoning
      </span>
    );
  }

  return (
    <span
      className={`${chip} bg-amber-500/10 text-amber-400 border-amber-500/30`}
      title="No API key configured. Agents returned scripted placeholders."
      data-testid="reasoning-badge"
    >
      <ShieldAlert className="h-3 w-3" />
      Mock — placeholders only
    </span>
  );
};

export const SandboxBadge: React.FC<{ mode: string | undefined }> = ({ mode }) => {
  const isolated = mode === 'docker';
  return (
    <span
      className={`${chip} ${
        isolated
          ? 'bg-emerald-500/10 text-emerald-400 border-emerald-500/30'
          : 'bg-amber-500/10 text-amber-400 border-amber-500/30'
      }`}
      title={
        isolated
          ? 'Tests ran in a network-isolated, resource-capped container.'
          : 'Tests ran directly on the host with no isolation.'
      }
      data-testid="sandbox-badge"
    >
      <Box className="h-3 w-3" />
      {isolated ? 'Docker sandbox' : 'No isolation'}
    </span>
  );
};

/**
 * Verification outcome.
 *
 * "No tests found" is a third state, not a pass or a fail: nothing was proven
 * either way, and collapsing it into "failed" sends people hunting a defect
 * that does not exist.
 */
export const VerificationBadge: React.FC<{ result?: TestResult | null }> = ({ result }) => {
  if (!result) {
    return (
      <span
        className={`${chip} bg-slate-500/10 text-slate-400 border-slate-500/30`}
        title="No test run recorded."
        data-testid="verification-badge"
      >
        <HelpCircle className="h-3 w-3" />
        Not run
      </span>
    );
  }

  if (result.no_tests_found) {
    return (
      <span
        className={`${chip} bg-amber-500/10 text-amber-400 border-amber-500/30`}
        title="The suite ran but contained no tests, so these changes are unverified."
        data-testid="verification-badge"
      >
        <HelpCircle className="h-3 w-3" />
        Unverified — no tests found
      </span>
    );
  }

  if (result.passed) {
    return (
      <span
        className={`${chip} bg-emerald-500/10 text-emerald-400 border-emerald-500/30`}
        data-testid="verification-badge"
      >
        <CheckCircle2 className="h-3 w-3" />
        {result.passed_tests}/{result.total_tests} passed
      </span>
    );
  }

  return (
    <span
      className={`${chip} bg-red-500/10 text-red-400 border-red-500/30`}
      data-testid="verification-badge"
    >
      <XCircle className="h-3 w-3" />
      {result.failed_tests} failed
    </span>
  );
};

/** Every honesty signal for one run, in a single row. */
export const RunBadgeRow: React.FC<{ run: AgentRun }> = ({ run }) => {
  const lastTest = run.test_results_json?.length
    ? run.test_results_json[run.test_results_json.length - 1]
    : null;

  return (
    <div className="flex flex-wrap items-center gap-2" data-testid="run-badge-row">
      <StatusBadge status={run.status} />
      <ReasoningBadge mode={run.llm_mode} />
      {lastTest && <SandboxBadge mode={lastTest.sandbox_mode} />}
      <VerificationBadge result={lastTest} />
    </div>
  );
};
