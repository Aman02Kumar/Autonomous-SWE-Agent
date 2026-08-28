import React from 'react';
import { CodeReview } from '../types';
import { ShieldCheck, Check } from 'lucide-react';

interface ReviewCardProps {
  review?: CodeReview;
}

export const ReviewCard: React.FC<ReviewCardProps> = ({ review }) => {
  if (!review) {
    return (
      <div className="text-center py-12 text-slate-500">
        <ShieldCheck className="h-8 w-8 mx-auto mb-2 opacity-30" />
        <p className="text-sm">Review Agent will perform automated security audit once tests pass...</p>
      </div>
    );
  }

  return (
    <div className="bg-slate-900/70 border border-slate-800 rounded-xl p-5 space-y-4">
      <div className="flex items-center justify-between pb-3 border-b border-slate-800">
        <div className="flex items-center space-x-2">
          <ShieldCheck className="h-5 w-5 text-emerald-400" />
          <h4 className="font-semibold text-white text-base">Automated Review Scorecard</h4>
        </div>
        <div className="flex items-center space-x-2">
          <span className="text-xs text-slate-400">Quality Score:</span>
          <span className="font-bold text-emerald-400 bg-emerald-500/10 px-2 py-0.5 rounded border border-emerald-500/20 text-sm">
            {review.quality_score} / 10
          </span>
        </div>
      </div>

      <p className="text-sm text-slate-300 bg-slate-950/60 p-3 rounded-lg border border-slate-800/80">
        {review.summary}
      </p>

      <div className="grid grid-cols-1 md:grid-cols-2 gap-4 text-xs">
        <div className="p-3 rounded-lg bg-slate-950/40 border border-slate-800">
          <p className="font-semibold text-slate-400 mb-2">Security & Vulnerability Checks</p>
          {review.security_concerns.length === 0 ? (
            <p className="text-emerald-400 flex items-center gap-1.5">
              <Check className="h-4 w-4" /> Zero security vulnerabilities detected
            </p>
          ) : (
            <ul className="text-rose-400 space-y-1">
              {review.security_concerns.map((c, i) => <li key={i}>• {c}</li>)}
            </ul>
          )}
        </div>

        <div className="p-3 rounded-lg bg-slate-950/40 border border-slate-800">
          <p className="font-semibold text-slate-400 mb-2">Scope Creep & Boundary Verification</p>
          {review.scope_violations.length === 0 ? (
            <p className="text-emerald-400 flex items-center gap-1.5">
              <Check className="h-4 w-4" /> Changes strictly confined to issue scope
            </p>
          ) : (
            <ul className="text-amber-400 space-y-1">
              {review.scope_violations.map((v, i) => <li key={i}>• {v}</li>)}
            </ul>
          )}
        </div>
      </div>
    </div>
  );
};
