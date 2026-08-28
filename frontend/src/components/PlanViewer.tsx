import React from 'react';
import { ExecutionPlan, CodeAnalysis } from '../types';
import { CheckCircle, Clock, Cpu, FileSearch } from 'lucide-react';

interface PlanViewerProps {
  plan?: ExecutionPlan;
  analysis?: CodeAnalysis;
}

export const PlanViewer: React.FC<PlanViewerProps> = ({ plan, analysis }) => {
  if (!plan && !analysis) {
    return (
      <div className="text-center py-12 text-slate-500">
        <Cpu className="h-8 w-8 mx-auto mb-2 opacity-40 animate-pulse" />
        <p className="text-sm">Planner and Analyzer agents will formulate execution steps shortly...</p>
      </div>
    );
  }

  return (
    <div className="space-y-6">
      {plan && (
        <div className="bg-slate-900/60 border border-slate-800 rounded-xl p-5">
          <div className="flex items-center justify-between mb-3">
            <h4 className="font-semibold text-white text-sm flex items-center gap-2">
              <Clock className="h-4 w-4 text-emerald-400" />
              Strategic Execution Plan
            </h4>
            <span className={`text-xs px-2.5 py-0.5 rounded-full font-medium uppercase border ${
              plan.risk_level === 'low' 
                ? 'bg-emerald-500/10 text-emerald-400 border-emerald-500/20' 
                : 'bg-amber-500/10 text-amber-400 border-amber-500/20'
            }`}>
              Risk: {plan.risk_level}
            </span>
          </div>

          <p className="text-sm text-slate-300 mb-4 bg-slate-950/60 p-3 rounded-lg border border-slate-800/80">
            {plan.problem_summary}
          </p>

          <div className="space-y-2.5">
            {plan.steps.map((step) => (
              <div 
                key={step.id} 
                className="flex items-start space-x-3 p-2.5 rounded-lg bg-slate-950/40 border border-slate-800/60 text-xs"
              >
                <CheckCircle className="h-4 w-4 text-emerald-400 shrink-0 mt-0.5" />
                <div className="flex-1">
                  <p className="font-medium text-slate-200">{step.description}</p>
                  <p className="text-[11px] font-mono text-slate-500 mt-0.5">Target: {step.target_area}</p>
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {analysis && (
        <div className="bg-slate-900/60 border border-slate-800 rounded-xl p-5">
          <div className="flex items-center justify-between mb-3">
            <h4 className="font-semibold text-white text-sm flex items-center gap-2">
              <FileSearch className="h-4 w-4 text-cyan-400" />
              Root Cause & Forensic Diagnosis
            </h4>
          </div>

          <div className="space-y-3 text-xs">
            <div>
              <p className="text-slate-400 font-medium mb-1">Diagnosed Root Cause:</p>
              <p className="bg-rose-500/10 text-rose-300 p-3 rounded-lg border border-rose-500/20">
                {analysis.root_cause}
              </p>
            </div>

            <div>
              <p className="text-slate-400 font-medium mb-1">Evidence & Code Finding:</p>
              <p className="font-mono bg-slate-950 p-3 rounded-lg border border-slate-800 text-slate-300">
                {analysis.evidence}
              </p>
            </div>

            <div>
              <p className="text-slate-400 font-medium mb-1">Fix Strategy:</p>
              <p className="bg-emerald-500/10 text-emerald-300 p-3 rounded-lg border border-emerald-500/20">
                {analysis.proposed_fix_strategy}
              </p>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
