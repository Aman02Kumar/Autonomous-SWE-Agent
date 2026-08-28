import React from 'react';
import { AlertTriangle, ShieldCheck, Cpu, Box, Github } from 'lucide-react';
import { SystemSettings } from '../types';

interface SystemBannerProps {
  settings: SystemSettings | null;
}

const Pill: React.FC<{
  icon: React.ReactNode;
  label: string;
  value: string;
  ok: boolean;
}> = ({ icon, label, value, ok }) => (
  <span
    className={`inline-flex items-center gap-1.5 rounded-md border px-2 py-1 text-[11px] font-medium ${
      ok
        ? 'border-emerald-500/30 bg-emerald-500/10 text-emerald-300'
        : 'border-amber-500/30 bg-amber-500/10 text-amber-300'
    }`}
    title={`${label}: ${value}`}
  >
    {icon}
    <span className="text-slate-400">{label}</span>
    <span>{value}</span>
  </span>
);

/**
 * Surfaces whether the system is doing real work or running on fallbacks.
 * Without this, mock reasoning and simulated pull requests are indistinguishable
 * from the real thing in the UI.
 */
export const SystemBanner: React.FC<SystemBannerProps> = ({ settings }) => {
  if (!settings) return null;

  const allLive =
    settings.llm_mode === 'live' &&
    settings.effective_sandbox_mode === 'docker' &&
    settings.github_mode === 'live';

  return (
    <div
      className={`rounded-xl border px-4 py-3 ${
        allLive
          ? 'border-emerald-500/30 bg-emerald-500/5'
          : 'border-amber-500/30 bg-amber-500/5'
      }`}
    >
      <div className="flex flex-wrap items-center gap-2">
        {allLive ? (
          <ShieldCheck className="h-4 w-4 text-emerald-400" />
        ) : (
          <AlertTriangle className="h-4 w-4 text-amber-400" />
        )}
        <span className="text-xs font-semibold text-slate-200">
          {allLive ? 'All subsystems live' : 'Running with fallbacks'}
        </span>

        <div className="ml-auto flex flex-wrap items-center gap-2">
          <Pill
            icon={<Cpu className="h-3 w-3" />}
            label="reasoning"
            value={settings.llm_mode === 'live' ? settings.gemini_model : 'mock'}
            ok={settings.llm_mode === 'live'}
          />
          <Pill
            icon={<Box className="h-3 w-3" />}
            label="sandbox"
            value={settings.effective_sandbox_mode}
            ok={settings.effective_sandbox_mode === 'docker'}
          />
          <Pill
            icon={<Github className="h-3 w-3" />}
            label="github"
            value={settings.github_mode}
            ok={settings.github_mode === 'live'}
          />
        </div>
      </div>

      {settings.warnings.length > 0 && (
        <ul className="mt-2 space-y-1 border-t border-slate-800/60 pt-2">
          {settings.warnings.map((warning) => (
            <li key={warning} className="text-[11px] leading-relaxed text-amber-300/90">
              • {warning}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
};
