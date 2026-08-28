import { describe, it, expect, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { Navbar } from './Navbar';
import { AuthStatus, CurrentUser } from '../types';

const noop = () => {};

const oauthReady: AuthStatus = {
  oauth_configured: true,
  mode: 'oauth',
  login_url: '/api/auth/github/login'
};

const noOauth: AuthStatus = {
  oauth_configured: false,
  mode: 'dev-stub',
  login_url: null
};

const signedIn: CurrentUser = {
  id: 'usr_1',
  username: 'aman',
  name: 'Aman Kumar',
  avatar_url: null,
  mode: 'oauth'
};

function renderNavbar(props: Partial<React.ComponentProps<typeof Navbar>> = {}) {
  return render(
    <Navbar
      currentView="dashboard"
      onNavigate={noop}
      onOpenNewRun={noop}
      user={null}
      authStatus={oauthReady}
      onLogout={noop}
      {...props}
    />
  );
}

describe('Navbar', () => {
  it('labels the launcher as opening a dialog, not starting a run', () => {
    // "Start Autonomous Run" belongs to the dialog's submit button. Using it
    // here too made two different actions look like the same one.
    const onOpenNewRun = vi.fn();
    renderNavbar({ onOpenNewRun });

    expect(screen.getByRole('button', { name: /new agent run/i })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /start autonomous run/i })).not.toBeInTheDocument();
  });

  it('opens the new-run dialog when clicked', async () => {
    const onOpenNewRun = vi.fn();
    renderNavbar({ onOpenNewRun });

    await userEvent.click(screen.getByRole('button', { name: /new agent run/i }));

    expect(onOpenNewRun).toHaveBeenCalledOnce();
  });

  it('offers sign-in when nobody is signed in', () => {
    renderNavbar({ user: null });

    const link = screen.getByRole('link', { name: /sign in with github/i });
    expect(link).toHaveAttribute('href', '/api/auth/github/login');
  });

  it('shows the real signed-in user, not a hardcoded name', () => {
    renderNavbar({ user: signedIn });

    expect(screen.getByText('Aman Kumar')).toBeInTheDocument();
    expect(screen.getByText(/signed in with github/i)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /sign in/i })).not.toBeInTheDocument();
  });

  it('falls back to initials when there is no avatar', () => {
    renderNavbar({ user: signedIn });
    expect(screen.getByText('AK')).toBeInTheDocument();
  });

  it('uses the avatar image when GitHub provides one', () => {
    renderNavbar({
      user: { ...signedIn, avatar_url: 'https://example.test/a.png' }
    });

    expect(screen.getByAltText('aman')).toHaveAttribute(
      'src',
      'https://example.test/a.png'
    );
  });

  it('signs the user out when the button is clicked', async () => {
    const onLogout = vi.fn();
    renderNavbar({ user: signedIn, onLogout });

    await userEvent.click(screen.getByRole('button', { name: /sign out/i }));

    expect(onLogout).toHaveBeenCalledOnce();
  });

  it('does not imply anyone is authenticated when OAuth is unconfigured', () => {
    // The old navbar showed a hardcoded "Aman Kumar / Connected" even though
    // nobody had signed in. That is the exact thing this must not do.
    renderNavbar({ user: null, authStatus: noOauth });

    expect(screen.getByText(/not signed in/i)).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: /sign in with github/i })).not.toBeInTheDocument();
  });

  it('treats a dev-stub identity as not really signed in', () => {
    renderNavbar({
      user: { ...signedIn, mode: 'dev-stub', username: 'local-developer' },
      authStatus: noOauth
    });

    expect(screen.getByText(/not signed in/i)).toBeInTheDocument();
    expect(screen.queryByText(/signed in with github/i)).not.toBeInTheDocument();
  });
});
