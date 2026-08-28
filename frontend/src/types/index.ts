export type AgentMode = 'issue_resolution' | 'test_generation';
export type RunStatus =
  | 'pending'
  /** Accepted, waiting for a slot because another run is in progress. */
  | 'queued'
  | 'running'
  | 'awaiting_approval'
  | 'completed'
  | 'failed'
  | 'rejected'
  /** Stopped on purpose by a person, part-way through. */
  | 'cancelled';

export type SandboxMode = 'docker' | 'local';

/**
 * Whether a run's reasoning was genuine.
 *
 * `degraded` is the important one: a key IS configured but the model could not
 * be reached, so scripted placeholders stood in. Showing that as `live` would be
 * the most misleading thing this UI could do.
 */
export type LlmMode = 'live' | 'degraded' | 'mock';

export interface CurrentUser {
  id: string;
  username: string;
  name?: string | null;
  email?: string | null;
  avatar_url?: string | null;
  /** `oauth` = really signed in. `dev-stub` = a labelled local placeholder. */
  mode: 'oauth' | 'dev-stub';
}

export interface AuthStatus {
  oauth_configured: boolean;
  mode: 'oauth' | 'dev-stub';
  login_url: string | null;
}

export interface PlanStep {
  id: number;
  description: string;
  target_area: string;
  status: 'pending' | 'in_progress' | 'completed' | 'failed';
}

export interface ExecutionPlan {
  problem_summary: string;
  likely_root_cause_areas: string[];
  steps: PlanStep[];
  risk_level: 'low' | 'medium' | 'high';
}

export interface CodeAnalysis {
  root_cause: string;
  affected_files: string[];
  affected_symbols: string[];
  evidence: string;
  proposed_fix_strategy: string;
  potential_side_effects: string[];
  required_tests: string[];
}

export interface TestResult {
  framework: string;
  /** Which runner actually executed: an isolated container, or a bare host process. */
  sandbox_mode: SandboxMode;
  passed: boolean;
  total_tests: number;
  passed_tests: number;
  failed_tests: number;
  failed_test_names: string[];
  raw_output: string;
  error_summary?: string;
  /**
   * The suite ran but contained no tests. A third state, not a pass or a fail:
   * nothing was proven either way.
   */
  no_tests_found?: boolean;
}

export interface CodeReview {
  approved: boolean;
  risk_assessment: 'low' | 'medium' | 'high';
  summary: string;
  security_concerns: string[];
  scope_violations: string[];
  quality_score: number;
  feedback_for_coder?: string;
}

export interface AgentLog {
  timestamp: string;
  agent_name: string;
  message: string;
  level: 'info' | 'warning' | 'error' | 'success';
  metadata?: any;
}

export interface AgentRun {
  id: string;
  repository_id?: string;
  repo_name?: string;
  repo_url?: string;
  mode: AgentMode;
  status: RunStatus | string;
  current_step: string;
  issue_id?: number;
  issue_title: string;
  issue_body: string;
  user_prompt?: string;
  base_branch: string;
  working_branch: string;
  workspace_path: string;
  plan_json?: ExecutionPlan;
  analysis_json?: CodeAnalysis;
  git_diff?: string;
  test_results_json?: TestResult[];
  review_json?: CodeReview;
  debug_attempts: number;
  review_attempts: number;
  human_approved: boolean;
  pr_url?: string;
  pr_number?: number;
  /** "mock" means the reasoning was scripted, not generated. */
  llm_mode?: LlmMode;
  sandbox_mode?: SandboxMode;
  error?: string;
  logs_json: AgentLog[];
  created_at: string;
  updated_at: string;
}

export interface Repository {
  id: string;
  name: string;
  owner: string;
  full_name?: string;
  url: string;
  clone_url?: string;
  default_branch: string;
  language?: string;
  /** True for placeholder entries shown before any real repo is connected. */
  simulated?: boolean;
}

export interface SystemSettings {
  llm_mode: LlmMode;
  llm_sdk?: string | null;
  gemini_model: string;
  has_gemini_key: boolean;
  mock_call_count: number;
  live_call_count: number;

  sandbox_mode: string;
  effective_sandbox_mode: SandboxMode;
  docker_available: boolean;

  github_mode: 'live' | 'simulated';
  has_github_token: boolean;
  oauth_configured: boolean;
  git_available: boolean;
  event_bus_backend: string;

  available_models: string[];
  warnings: string[];
}
