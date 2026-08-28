import React from 'react';
import { TestResult, AgentLog } from '../types';
import { Terminal, CheckCircle2, XCircle, ShieldAlert } from 'lucide-react';

interface TestConsoleProps {
  testResults?: TestResult[];
  logs: AgentLog[];
}

export const TestConsole: React.FC<TestConsoleProps> = ({ testResults, logs }) => {
  const latestResult =
    testResults && testResults.length > 0 ? testResults[testResults.length - 1] : null;

  // Name the runner that actually executed. This used to always say "Docker
  // Sandbox" even though execution was a plain local subprocess.
  const isDocker = latestResult?.sandbox_mode === 'docker';
  const runnerLabel = isDocker ? 'Docker sandbox' : 'Local subprocess';

  return (
    <div className="space-y-4">
      {latestResult && (
        <div
          className={`p-4 rounded-xl border flex items-center justify-between ${
            latestResult.passed
              ? 'bg-emerald-500/10 border-emerald-500/30 text-emerald-300'
              : 'bg-rose-500/10 border-rose-500/30 text-rose-300'
          }`}
        >
          <div className="flex items-center space-x-3">
            {latestResult.passed ? (
              <CheckCircle2 className="h-6 w-6 text-emerald-400" />
            ) : (
              <XCircle className="h-6 w-6 text-rose-400" />
            )}
            <div>
              <p className="font-semibold text-sm">
                {runnerLabel}: {latestResult.passed ? 'all tests passed' : 'tests failed'}
              </p>
              <p className="text-xs opacity-80">
                {latestResult.passed_tests} passed, {latestResult.failed_tests} failed (
                {latestResult.framework})
              </p>
            </div>
          </div>
          <span className="font-mono text-xs px-2.5 py-1 rounded bg-slate-900 border border-slate-700">
            Exit code: {latestResult.passed ? '0 (PASS)' : 'non-zero (FAIL)'}
          </span>
        </div>
      )}

      {latestResult && !isDocker && (
        <div className="flex items-start gap-2 rounded-lg border border-amber-500/30 bg-amber-500/10 px-3 py-2 text-[11px] text-amber-300">
          <ShieldAlert className="mt-0.5 h-3.5 w-3.5 shrink-0" />
          <span>
            These tests ran as a subprocess on the API host with no isolation, resource
            caps, or network restrictions. Set <code>SANDBOX_MODE=docker</code> for a
            contained sandbox.
          </span>
        </div>
      )}

      {latestResult?.failed_test_names && latestResult.failed_test_names.length > 0 && (
        <div className="rounded-lg border border-rose-500/30 bg-rose-500/5 px-3 py-2">
          <p className="text-[11px] font-semibold text-rose-300 mb-1">Failing tests</p>
          <ul className="space-y-0.5">
            {latestResult.failed_test_names.map((name) => (
              <li key={name} className="font-mono text-[11px] text-rose-200/90">
                {name}
              </li>
            ))}
          </ul>
        </div>
      )}

      <div className="bg-slate-950 border border-slate-800 rounded-xl overflow-hidden shadow-2xl">
        <div className="bg-slate-900 px-4 py-2.5 border-b border-slate-800 flex items-center justify-between">
          <div className="flex items-center space-x-2 text-slate-400 text-xs font-mono">
            <Terminal className="h-4 w-4 text-emerald-400" />
            <span>Sandbox output &amp; agent event stream</span>
          </div>
          <span className="text-[10px] text-slate-500 font-mono">
            {logs.length} events
          </span>
        </div>

        <div className="p-4 font-mono text-xs max-h-[400px] overflow-y-auto space-y-2 bg-[#02040a]">
          {logs.length === 0 && (
            <p className="text-slate-600">No events yet.</p>
          )}

          {logs.map((log, idx) => {
            let color = 'text-slate-300';
            if (log.level === 'success') color = 'text-emerald-400';
            if (log.level === 'warning') color = 'text-amber-400';
            if (log.level === 'error') color = 'text-rose-400';

            return (
              <div key={`${log.timestamp}-${idx}`} className="flex items-start space-x-2 leading-relaxed">
                <span className="text-slate-600 shrink-0">
                  [{log.timestamp.split('T')[1]?.slice(0, 8) || '00:00:00'}]
                </span>
                <span className="text-cyan-400 font-semibold shrink-0">[{log.agent_name}]:</span>
                <span className={color}>{log.message}</span>
              </div>
            );
          })}

          {latestResult?.raw_output && (
            <div className="pt-3 border-t border-slate-900">
              <p className="text-slate-500 font-semibold mb-1">
                --- {runnerLabel.toUpperCase()} STDOUT ---
              </p>
              <pre className="text-slate-400 whitespace-pre-wrap">{latestResult.raw_output}</pre>
            </div>
          )}
        </div>
      </div>
    </div>
  );
};
