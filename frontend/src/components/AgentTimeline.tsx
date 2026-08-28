import React from 'react';
import { 
  Brain, Search, FileCode2, Wrench, FlaskConical, 
  RotateCcw, ShieldCheck, CheckCircle2, Loader2 
} from 'lucide-react';
import { AgentRun } from '../types';

interface AgentTimelineProps {
  run: AgentRun;
}

const STEPS = [
  { id: 'planner', label: 'Planner Agent', icon: Brain, desc: 'Structured task plan' },
  { id: 'explorer', label: 'Repo Explorer', icon: Search, desc: 'Codebase context' },
  { id: 'analyzer', label: 'Code Analyzer', icon: FileCode2, desc: 'Root cause diagnosis' },
  { id: 'coder', label: 'Coding Agent', icon: Wrench, desc: 'Surgical patch diff' },
  { id: 'tester', label: 'Docker Sandbox', icon: FlaskConical, desc: 'Isolated test execution' },
  { id: 'debugger', label: 'Self-Healing Debugger', icon: RotateCcw, desc: 'Failure remediation' },
  { id: 'reviewer', label: 'Review Agent', icon: ShieldCheck, desc: 'Security & quality' },
  { id: 'completed', label: 'Draft PR Created', icon: CheckCircle2, desc: 'Human signoff' },
];

export const AgentTimeline: React.FC<AgentTimelineProps> = ({ run }) => {
  const getStepStatus = (stepId: string, index: number) => {
    const currentStepIndex = STEPS.findIndex(s => s.id === run.current_step);
    
    if (run.status === 'completed') return 'completed';
    if (run.status === 'failed' && run.current_step === stepId) return 'failed';
    if (run.current_step === stepId) return 'running';
    if (currentStepIndex > index || (currentStepIndex === -1 && String(run.status) === 'completed')) return 'completed';
    return 'pending';
  };

  return (
    <div className="bg-slate-900/90 border border-slate-800 rounded-xl p-5 shadow-xl">
      <div className="flex items-center justify-between mb-4 pb-3 border-b border-slate-800">
        <div>
          <h3 className="font-semibold text-white text-base">Multi-Agent Workflow</h3>
          <p className="text-xs text-slate-400">Autonomous LangGraph state progression</p>
        </div>
        {run.status === 'running' && (
          <span className="flex items-center space-x-1.5 text-xs text-amber-400 bg-amber-400/10 px-2.5 py-1 rounded-full border border-amber-400/20 animate-pulse">
            <Loader2 className="h-3 w-3 animate-spin" />
            <span>Agent Active</span>
          </span>
        )}
        {run.status === 'completed' && (
          <span className="flex items-center space-x-1.5 text-xs text-emerald-400 bg-emerald-400/10 px-2.5 py-1 rounded-full border border-emerald-400/20">
            <CheckCircle2 className="h-3 w-3" />
            <span>Completed</span>
          </span>
        )}
      </div>

      <div className="relative space-y-4">
        {STEPS.map((step, idx) => {
          const status = getStepStatus(step.id, idx);
          const Icon = step.icon;

          return (
            <div key={step.id} className="relative flex items-start space-x-3.5 group">
              {idx < STEPS.length - 1 && (
                <div 
                  className={`absolute left-4 top-8 -bottom-4 w-0.5 transition-colors ${
                    status === 'completed' ? 'bg-emerald-500/50' : 'bg-slate-800'
                  }`} 
                />
              )}

              <div 
                className={`relative z-10 h-8 w-8 rounded-lg flex items-center justify-center transition-all ${
                  status === 'completed' 
                    ? 'bg-emerald-500/20 text-emerald-400 border border-emerald-500/40 shadow-sm shadow-emerald-500/20'
                    : status === 'running'
                    ? 'bg-amber-500/20 text-amber-400 border border-amber-500/40 animate-pulse ring-2 ring-amber-500/20'
                    : status === 'failed'
                    ? 'bg-rose-500/20 text-rose-400 border border-rose-500/40'
                    : 'bg-slate-800/80 text-slate-500 border border-slate-700/50'
                }`}
              >
                {status === 'running' ? (
                  <Loader2 className="h-4 w-4 animate-spin text-amber-400" />
                ) : (
                  <Icon className="h-4 w-4" />
                )}
              </div>

              <div className="flex-1 min-w-0">
                <div className="flex items-center justify-between">
                  <p className={`text-sm font-medium ${
                    status === 'running' ? 'text-amber-300 font-semibold' : 
                    status === 'completed' ? 'text-slate-200' : 'text-slate-500'
                  }`}>
                    {step.label}
                  </p>
                  {step.id === 'debugger' && run.debug_attempts > 0 && (
                    <span className="text-[11px] font-mono px-2 py-0.5 rounded bg-purple-500/10 text-purple-400 border border-purple-500/20">
                      Attempt {run.debug_attempts}
                    </span>
                  )}
                </div>
                <p className="text-xs text-slate-400 truncate">{step.desc}</p>
              </div>
            </div>
          );
        })}
      </div>
    </div>
  );
};
