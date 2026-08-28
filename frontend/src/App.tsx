import React, { useState, useEffect, useCallback, useRef } from 'react';
import { Navbar } from './components/Navbar';
import { Dashboard } from './pages/Dashboard';
import { RunDetail } from './pages/RunDetail';
import { Repositories } from './pages/Repositories';
import { NewRunModal } from './components/NewRunModal';
import { SystemBanner } from './components/SystemBanner';
import {
  AgentRun,
  Repository,
  AgentMode,
  SystemSettings,
  CurrentUser,
  AuthStatus
} from './types';
import {
  ApiError,
  fetchRuns,
  fetchRun,
  createRun,
  fetchRepos,
  fetchSettings,
  fetchAuthStatus,
  fetchCurrentUser,
  logout as logoutRequest
} from './services/api';

// The live stream is the WebSocket; this is only a slow safety net in case a
// socket event is missed or the connection is down.
const FALLBACK_POLL_MS = 30_000;

export const App: React.FC = () => {
  const [currentView, setCurrentView] = useState<'dashboard' | 'repositories'>('dashboard');
  const [runs, setRuns] = useState<AgentRun[]>([]);
  const [repos, setRepos] = useState<Repository[]>([]);
  const [settings, setSettings] = useState<SystemSettings | null>(null);
  const [selectedRunId, setSelectedRunId] = useState<string | null>(null);
  const [isNewRunOpen, setIsNewRunOpen] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [user, setUser] = useState<CurrentUser | null>(null);
  const [authStatus, setAuthStatus] = useState<AuthStatus | null>(null);

  const selectedRunIdRef = useRef<string | null>(null);
  selectedRunIdRef.current = selectedRunId;

  const selectedRun = selectedRunId
    ? runs.find((r) => r.id === selectedRunId) ?? null
    : null;

  const loadAuth = useCallback(async () => {
    try {
      const [status, me] = await Promise.all([fetchAuthStatus(), fetchCurrentUser()]);
      setAuthStatus(status);
      setUser(me);
    } catch (e) {
      console.error('Auth check failed', e);
    }
  }, []);

  const loadData = useCallback(async () => {
    try {
      const [runsData, reposData] = await Promise.all([fetchRuns(), fetchRepos()]);
      setRuns(runsData);
      setRepos(reposData);
      setError(null);
    } catch (e) {
      // Being signed out is an expected state, not a failure. Prompt instead of
      // showing a raw error every three seconds.
      if (e instanceof ApiError && e.needsLogin) {
        setUser(null);
        setRuns([]);
        setError('Sign in with GitHub to see your runs.');
        return;
      }
      setError(e instanceof Error ? e.message : 'Failed to load data');
    }
  }, []);

  const handleLogout = useCallback(async () => {
    try {
      await logoutRequest();
    } catch {
      /* clearing the local session matters more than the request succeeding */
    }
    setUser(null);
    setSelectedRunId(null);
    setRuns([]);
    loadAuth();
  }, [loadAuth]);

  const refreshRun = useCallback(async (runId: string) => {
    try {
      const updated = await fetchRun(runId);
      setRuns((prev) => {
        const idx = prev.findIndex((r) => r.id === updated.id);
        if (idx === -1) return [updated, ...prev];
        const next = [...prev];
        next[idx] = updated;
        return next;
      });
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Failed to refresh run');
    }
  }, []);

  useEffect(() => {
    loadAuth();
    loadData();
    fetchSettings().then(setSettings).catch(() => setSettings(null));
    const interval = window.setInterval(loadData, FALLBACK_POLL_MS);
    return () => window.clearInterval(interval);
  }, [loadAuth, loadData]);

  const handleCreateRun = async (data: {
    repo_name: string;
    issue_title: string;
    issue_body: string;
    issue_id?: number;
    mode: AgentMode;
    user_prompt?: string;
    repo_url?: string;
    base_branch?: string;
  }) => {
    try {
      const created = await createRun(data);
      setIsNewRunOpen(false);
      setRuns((prev) => [created, ...prev]);
      setSelectedRunId(created.id);
      setError(null);
    } catch (e) {
      setError(e instanceof Error ? e.message : 'Error launching run');
    }
  };

  return (
    <div className="min-h-screen bg-[#030712] text-slate-100 font-sans">
      <Navbar
        currentView={currentView}
        onNavigate={(view) => {
          setSelectedRunId(null);
          setCurrentView(view);
        }}
        onOpenNewRun={() => setIsNewRunOpen(true)}
        user={user}
        authStatus={authStatus}
        onLogout={handleLogout}
      />

      <main className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 py-8 space-y-4">
        <SystemBanner settings={settings} />

        {error && (
          <div className="rounded-lg border border-red-500/40 bg-red-500/10 px-4 py-3 text-xs text-red-300">
            {error}
          </div>
        )}

        {selectedRun ? (
          <RunDetail
            run={selectedRun}
            onBack={() => setSelectedRunId(null)}
            onRefresh={() => refreshRun(selectedRun.id)}
          />
        ) : currentView === 'dashboard' ? (
          <Dashboard
            runs={runs}
            onSelectRun={(run) => setSelectedRunId(run.id)}
            onOpenNewRun={() => setIsNewRunOpen(true)}
            // An empty list means something different when you could sign in
            // but haven't: hidden, not absent.
            signedOut={Boolean(authStatus?.oauth_configured) && user?.mode !== 'oauth'}
          />
        ) : (
          <Repositories
            repos={repos}
            onReload={loadData}
            onSelectRepoIssue={(repoName, title, body) => {
              handleCreateRun({
                repo_name: repoName,
                issue_title: title,
                issue_body: body,
                mode: 'issue_resolution'
              });
            }}
          />
        )}
      </main>

      <NewRunModal
        isOpen={isNewRunOpen}
        onClose={() => setIsNewRunOpen(false)}
        repos={repos}
        onSubmit={handleCreateRun}
      />
    </div>
  );
};

export default App;
