import { describe, it, expect, vi, beforeEach } from 'vitest';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { NewRunModal } from './NewRunModal';
import { Repository } from '../types';
import * as api from '../services/api';

const realRepo: Repository = {
  id: 'repo_1',
  name: 'IMAGIFY',
  owner: 'Aman02Kumar',
  full_name: 'Aman02Kumar/IMAGIFY',
  url: 'https://github.com/Aman02Kumar/IMAGIFY',
  clone_url: 'https://github.com/Aman02Kumar/IMAGIFY.git',
  default_branch: 'main',
  language: 'JavaScript'
};

const placeholderRepo: Repository = {
  id: 'demo-project',
  name: 'demo-project',
  owner: 'demo-org',
  full_name: 'demo-org/demo-project',
  url: 'https://github.com/demo-org/demo-project',
  default_branch: 'main',
  language: 'Python',
  simulated: true
};

function renderModal(props: Partial<React.ComponentProps<typeof NewRunModal>> = {}) {
  const onSubmit = vi.fn();
  render(
    <NewRunModal
      isOpen
      onClose={() => {}}
      repos={[realRepo]}
      onSubmit={onSubmit}
      {...props}
    />
  );
  return { onSubmit };
}

describe('NewRunModal', () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it('lists the connected repositories instead of hardcoded ones', () => {
    renderModal({ repos: [realRepo, placeholderRepo] });

    expect(screen.getByRole('option', { name: /Aman02Kumar\/IMAGIFY/ })).toBeInTheDocument();
    // The old version offered a "payment-service" that did not exist.
    expect(screen.queryByRole('option', { name: /payment-service/ })).not.toBeInTheDocument();
  });

  it('starts with empty fields rather than example JWT text', () => {
    renderModal();

    expect(screen.getByLabelText(/issue title/i)).toHaveValue('');
    expect(screen.getByLabelText(/issue description/i)).toHaveValue('');
  });

  it('submits the full owner/name so the backend can clone', async () => {
    const { onSubmit } = renderModal();

    await userEvent.type(screen.getByLabelText(/issue title/i), 'Login breaks on empty password');
    await userEvent.type(screen.getByLabelText(/issue description/i), 'Steps to reproduce...');
    await userEvent.click(screen.getByRole('button', { name: /start autonomous run/i }));

    expect(onSubmit).toHaveBeenCalledOnce();
    const payload = onSubmit.mock.calls[0][0];
    // "IMAGIFY" alone would make the backend treat this as the bundled demo.
    expect(payload.repo_name).toBe('Aman02Kumar/IMAGIFY');
    expect(payload.repo_url).toBe('https://github.com/Aman02Kumar/IMAGIFY.git');
    expect(payload.base_branch).toBe('main');
  });

  it('does not overwrite typed text when the mode is changed', async () => {
    renderModal();

    const title = screen.getByLabelText(/issue title/i);
    await userEvent.type(title, 'My own issue');

    await userEvent.click(screen.getByRole('button', { name: /test generation/i }));

    // The old version replaced this with canned JWT example text.
    expect(title).toHaveValue('My own issue');
  });

  it('loads real issues and fills the fields when one is picked', async () => {
    vi.spyOn(api, 'fetchRepoIssues').mockResolvedValue([
      { number: 7, title: 'Crash on upload', body: 'Large files fail.' }
    ]);

    const { onSubmit } = renderModal();

    await userEvent.click(screen.getByRole('button', { name: /load issues/i }));
    await waitFor(() => expect(screen.getByLabelText(/pick an open github issue/i)).toBeInTheDocument());

    await userEvent.selectOptions(
      screen.getByLabelText(/pick an open github issue/i),
      '7'
    );

    expect(screen.getByLabelText(/issue title/i)).toHaveValue('Crash on upload');
    expect(screen.getByLabelText(/issue description/i)).toHaveValue('Large files fail.');

    await userEvent.click(screen.getByRole('button', { name: /start autonomous run/i }));
    expect(onSubmit.mock.calls[0][0].issue_id).toBe(7);
  });

  it('surfaces the reason when issues cannot be loaded', async () => {
    vi.spyOn(api, 'fetchRepoIssues').mockRejectedValue(new Error('GitHub API 404: Not Found'));

    renderModal();
    await userEvent.click(screen.getByRole('button', { name: /load issues/i }));

    await waitFor(() =>
      expect(screen.getByText(/GitHub API 404/)).toBeInTheDocument()
    );
  });

  it('warns that a placeholder repository is not real code', () => {
    renderModal({ repos: [placeholderRepo] });

    // The word "placeholder" also appears in the option label, so assert on the
    // warning's own wording.
    expect(
      screen.getByText(/connect a real repository to run against your own code/i)
    ).toBeInTheDocument();
  });

  it('tells the user to connect a repository when none exist', () => {
    renderModal({ repos: [] });

    expect(screen.getByText(/no repositories connected yet/i)).toBeInTheDocument();
    // The form is not rendered, so starting a run must be impossible.
    expect(screen.getByRole('button', { name: /start autonomous run/i })).toBeDisabled();
  });

  it('can always be dismissed, even with no repositories connected', async () => {
    // The footer used to live inside the form, which only renders when repos
    // exist -- leaving the dialog with no Cancel button at all.
    const onClose = vi.fn();
    render(<NewRunModal isOpen onClose={onClose} repos={[]} onSubmit={() => {}} />);

    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }));

    expect(onClose).toHaveBeenCalledOnce();
  });

  it('cancels from the normal form state too', async () => {
    const onClose = vi.fn();
    render(<NewRunModal isOpen onClose={onClose} repos={[realRepo]} onSubmit={() => {}} />);

    await userEvent.click(screen.getByRole('button', { name: /^cancel$/i }));

    expect(onClose).toHaveBeenCalledOnce();
  });

  it('closes via the ✕ button as well', async () => {
    const onClose = vi.fn();
    render(<NewRunModal isOpen onClose={onClose} repos={[realRepo]} onSubmit={() => {}} />);

    await userEvent.click(screen.getByRole('button', { name: /close/i }));

    expect(onClose).toHaveBeenCalledOnce();
  });
});
