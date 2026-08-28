import React from 'react';
import { Bot, Sparkles, Github, LogOut, User as UserIcon } from 'lucide-react';
import { CurrentUser, AuthStatus } from '../types';
import { GITHUB_LOGIN_URL } from '../services/api';

interface NavbarProps {
  currentView: 'dashboard' | 'repositories';
  onNavigate: (view: 'dashboard' | 'repositories') => void;
  onOpenNewRun: () => void;
  user: CurrentUser | null;
  authStatus: AuthStatus | null;
  onLogout: () => void;
}

/** Initials for the avatar fallback, e.g. "Aman Kumar" -> "AK". */
function initials(user: CurrentUser): string {
  const source = user.name?.trim() || user.username || '?';
  const parts = source.split(/\s+/).filter(Boolean);
  if (parts.length >= 2) {
    return (parts[0][0] + parts[1][0]).toUpperCase();
  }
  return source.slice(0, 2).toUpperCase();
}

export const Navbar: React.FC<NavbarProps> = ({
  currentView,
  onNavigate,
  onOpenNewRun,
  user,
  authStatus,
  onLogout
}) => {
  // Signing in is only possible once a GitHub OAuth app is configured.
  const canSignIn = authStatus?.oauth_configured ?? false;
  const reallySignedIn = user?.mode === 'oauth';

  return (
    <header className="border-b border-slate-800 bg-slate-900/80 backdrop-blur-md sticky top-0 z-40">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 h-16 flex items-center justify-between">
        <div className="flex items-center space-x-6">
          <div
            className="flex items-center space-x-3 cursor-pointer"
            onClick={() => onNavigate('dashboard')}
          >
            <div className="h-9 w-9 rounded-xl bg-gradient-to-tr from-emerald-500 to-cyan-500 flex items-center justify-center shadow-lg shadow-emerald-500/20">
              <Bot className="h-5 w-5 text-slate-950 font-bold" />
            </div>
            <span className="font-bold text-lg text-white tracking-tight">
              Autonomous SWE Agent
            </span>
          </div>

          <nav className="hidden md:flex items-center space-x-1 pl-4 border-l border-slate-800">
            <button
              onClick={() => onNavigate('dashboard')}
              className={`px-3 py-1.5 rounded-lg text-sm font-medium transition-colors ${
                currentView === 'dashboard'
                  ? 'bg-slate-800 text-white shadow-sm'
                  : 'text-slate-400 hover:text-slate-200 hover:bg-slate-800/50'
              }`}
            >
              Runs &amp; Activity
            </button>
            <button
              onClick={() => onNavigate('repositories')}
              className={`px-3 py-1.5 rounded-lg text-sm font-medium transition-colors ${
                currentView === 'repositories'
                  ? 'bg-slate-800 text-white shadow-sm'
                  : 'text-slate-400 hover:text-slate-200 hover:bg-slate-800/50'
              }`}
            >
              Repositories
            </button>
          </nav>
        </div>

        <div className="flex items-center space-x-4">
          <button
            onClick={onOpenNewRun}
            className="flex items-center space-x-2 bg-gradient-to-r from-emerald-500 to-teal-500 hover:from-emerald-400 hover:to-teal-400 text-slate-950 font-semibold px-4 py-2 rounded-lg text-sm shadow-md shadow-emerald-500/15 transition-all transform active:scale-95"
          >
            <Sparkles className="h-4 w-4" />
            {/* Same wording as the dashboard button: both open the same dialog. */}
            <span>New Agent Run</span>
          </button>

          <div className="h-4 w-[1px] bg-slate-800" />

          {reallySignedIn && user ? (
            <div className="flex items-center space-x-3">
              {user.avatar_url ? (
                <img
                  src={user.avatar_url}
                  alt={user.username}
                  className="h-8 w-8 rounded-full border border-emerald-500/40"
                />
              ) : (
                <div className="h-8 w-8 rounded-full bg-emerald-500/20 border border-emerald-500/40 flex items-center justify-center font-bold text-emerald-400 text-xs">
                  {initials(user)}
                </div>
              )}
              <div className="hidden sm:block text-left">
                <p className="font-semibold text-slate-200 text-xs">
                  {user.name || user.username}
                </p>
                <p className="text-[11px] text-emerald-400">Signed in with GitHub</p>
              </div>
              <button
                onClick={onLogout}
                title="Sign out"
                aria-label="Sign out"
                className="p-2 rounded-lg text-slate-400 hover:text-white hover:bg-slate-800 transition-colors"
              >
                <LogOut className="h-4 w-4" />
              </button>
            </div>
          ) : canSignIn ? (
            <a
              href={GITHUB_LOGIN_URL}
              className="flex items-center space-x-2 bg-slate-800 hover:bg-slate-700 border border-slate-700 text-slate-100 font-semibold px-4 py-2 rounded-lg text-sm transition-colors"
            >
              <Github className="h-4 w-4" />
              <span>Sign in with GitHub</span>
            </a>
          ) : (
            /*
             * No OAuth app configured. Say so plainly rather than showing a
             * name that implies someone is authenticated when nobody is.
             */
            <div
              className="flex items-center space-x-2 text-xs text-amber-400/90"
              title="No GitHub OAuth app configured, so nobody is really signed in."
            >
              <UserIcon className="h-4 w-4" />
              <div className="hidden sm:block text-left">
                <p className="font-semibold">Local developer</p>
                <p className="text-[11px] text-amber-500/80">Not signed in</p>
              </div>
            </div>
          )}
        </div>
      </div>
    </header>
  );
};
