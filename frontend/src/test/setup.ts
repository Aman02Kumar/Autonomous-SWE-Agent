import '@testing-library/jest-dom/vitest';
import { afterEach, vi } from 'vitest';
import { cleanup } from '@testing-library/react';

// Unmount between tests so one test's DOM cannot satisfy another's queries.
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});
