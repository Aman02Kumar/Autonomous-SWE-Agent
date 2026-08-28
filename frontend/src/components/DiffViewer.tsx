import React from 'react';
import { GitCommit, Code } from 'lucide-react';

interface DiffViewerProps {
  diff?: string;
}

export const DiffViewer: React.FC<DiffViewerProps> = ({ diff }) => {
  if (!diff || diff.trim() === '') {
    return (
      <div className="text-center py-16 text-slate-500 bg-slate-900/40 rounded-xl border border-slate-800">
        <Code className="h-8 w-8 mx-auto mb-2 opacity-30" />
        <p className="text-sm">Coding Agent has not generated code modifications yet...</p>
      </div>
    );
  }

  const lines = diff.split('\n');

  return (
    <div className="bg-slate-950 border border-slate-800 rounded-xl overflow-hidden shadow-2xl">
      <div className="bg-slate-900/90 px-4 py-3 border-b border-slate-800 flex items-center justify-between">
        <div className="flex items-center space-x-2">
          <GitCommit className="h-4 w-4 text-emerald-400" />
          <span className="font-mono text-xs text-slate-300 font-semibold">Unified Git Patch Inspector</span>
        </div>
        <span className="text-[11px] text-slate-400 font-mono">
          {lines.filter(l => l.startsWith('+')).length} additions, {lines.filter(l => l.startsWith('-')).length} deletions
        </span>
      </div>

      <div className="p-4 font-mono text-xs overflow-x-auto max-h-[500px]">
        {lines.map((line, idx) => {
          let bgClass = 'text-slate-400';
          if (line.startsWith('+') && !line.startsWith('+++')) {
            bgClass = 'bg-emerald-500/15 text-emerald-300 font-medium';
          } else if (line.startsWith('-') && !line.startsWith('---')) {
            bgClass = 'bg-rose-500/15 text-rose-300 font-medium';
          } else if (line.startsWith('@@')) {
            bgClass = 'text-cyan-400 bg-cyan-500/10 font-bold';
          } else if (line.startsWith('diff') || line.startsWith('index') || line.startsWith('---') || line.startsWith('+++')) {
            bgClass = 'text-purple-400 font-semibold';
          }

          return (
            <div key={idx} className={`px-2 py-0.5 rounded-sm flex items-start ${bgClass}`}>
              <span className="w-8 select-none text-slate-600 text-right pr-3 shrink-0">{idx + 1}</span>
              <span className="whitespace-pre">{line}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
};
