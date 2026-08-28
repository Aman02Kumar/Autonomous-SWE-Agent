import { describe, it, expect } from 'vitest';
import { render, screen } from '@testing-library/react';
import {
  ReasoningBadge,
  SandboxBadge,
  StatusBadge,
  VerificationBadge
} from './RunBadges';
import { TestResult } from '../types';

function testResult(overrides: Partial<TestResult> = {}): TestResult {
  return {
    framework: 'pytest',
    sandbox_mode: 'docker',
    passed: true,
    total_tests: 5,
    passed_tests: 5,
    failed_tests: 0,
    failed_test_names: [],
    raw_output: '',
    ...overrides
  };
}

describe('ReasoningBadge', () => {
  it('marks real inference as real', () => {
    render(<ReasoningBadge mode="live" />);
    expect(screen.getByTestId('reasoning-badge')).toHaveTextContent('Real reasoning');
  });

  it('says plainly when output was NOT real reasoning', () => {
    // The dangerous case: a key is configured, so the run looks legitimate, but
    // the model was unreachable and fixtures stood in.
    render(<ReasoningBadge mode="degraded" />);

    const badge = screen.getByTestId('reasoning-badge');
    expect(badge).toHaveTextContent(/not real reasoning/i);
    expect(badge.className).toContain('red');
  });

  it('distinguishes mock mode from degraded', () => {
    render(<ReasoningBadge mode="mock" />);
    expect(screen.getByTestId('reasoning-badge')).toHaveTextContent(/placeholders only/i);
  });

  it('treats an unknown mode as not-live rather than assuming the best', () => {
    render(<ReasoningBadge mode={undefined} />);
    expect(screen.getByTestId('reasoning-badge')).not.toHaveTextContent('Real reasoning');
  });
});

describe('SandboxBadge', () => {
  it('shows isolation when tests ran in a container', () => {
    render(<SandboxBadge mode="docker" />);
    expect(screen.getByTestId('sandbox-badge')).toHaveTextContent('Docker sandbox');
  });

  it('warns clearly when tests ran on the host', () => {
    render(<SandboxBadge mode="local" />);

    const badge = screen.getByTestId('sandbox-badge');
    expect(badge).toHaveTextContent('No isolation');
    expect(badge.className).toContain('amber');
  });
});

describe('VerificationBadge', () => {
  it('reports a passing suite with counts', () => {
    render(<VerificationBadge result={testResult()} />);
    expect(screen.getByTestId('verification-badge')).toHaveTextContent('5/5 passed');
  });

  it('reports failures', () => {
    render(
      <VerificationBadge result={testResult({ passed: false, passed_tests: 3, failed_tests: 2 })} />
    );
    expect(screen.getByTestId('verification-badge')).toHaveTextContent('2 failed');
  });

  it('treats "no tests found" as unverified, not as a failure', () => {
    // A third state: nothing was proven either way. Calling it a failure sends
    // people hunting a defect that does not exist.
    render(
      <VerificationBadge
        result={testResult({ passed: false, total_tests: 0, no_tests_found: true })}
      />
    );

    const badge = screen.getByTestId('verification-badge');
    expect(badge).toHaveTextContent(/unverified/i);
    expect(badge).not.toHaveTextContent(/failed/i);
  });

  it('says "not run" when there is no result at all', () => {
    render(<VerificationBadge result={null} />);
    expect(screen.getByTestId('verification-badge')).toHaveTextContent('Not run');
  });
});

describe('StatusBadge', () => {
  it.each([
    ['queued', 'Queued'],
    ['running', 'Running'],
    ['awaiting_approval', 'Awaiting approval'],
    ['completed', 'Completed'],
    ['cancelled', 'Cancelled'],
    ['failed', 'Failed']
  ])('renders %s', (status, label) => {
    render(<StatusBadge status={status} />);
    expect(screen.getByTestId('status-badge')).toHaveTextContent(label);
  });

  it('falls back safely for an unrecognised status', () => {
    render(<StatusBadge status="something_new" />);
    expect(screen.getByTestId('status-badge')).toBeInTheDocument();
  });
});
