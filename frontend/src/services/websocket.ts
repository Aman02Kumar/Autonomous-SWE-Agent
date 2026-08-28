/**
 * WebSocket connection manager for the live run stream.
 *
 * The backend has always exposed /ws/runs/{id}, but the UI polled every 3s
 * instead of connecting. This subscribes properly, with heartbeats and
 * exponential-backoff reconnect, and reports its state so the UI can show
 * whether updates are live or falling back to polling.
 */

export type RunEventType =
  | 'run_started'
  | 'step_completed'
  | 'awaiting_approval'
  | 'run_completed'
  | 'run_approved'
  | 'run_rejected'
  | 'run_failed'
  | 'pong';

export interface RunEvent {
  event: RunEventType;
  run_id: string;
  data: any;
}

export type ConnectionState = 'connecting' | 'open' | 'closed' | 'reconnecting';

const PING_INTERVAL_MS = 25_000;
const MAX_RECONNECT_DELAY_MS = 30_000;
const BASE_RECONNECT_DELAY_MS = 1_000;

function socketUrl(runId: string): string {
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
  return `${protocol}//${window.location.host}/ws/runs/${runId}`;
}

export class RunSocket {
  private socket: WebSocket | null = null;
  private pingTimer: number | null = null;
  private reconnectTimer: number | null = null;
  private attempts = 0;
  private closedByCaller = false;

  constructor(
    private readonly runId: string,
    private readonly onEvent: (event: RunEvent) => void,
    private readonly onStateChange?: (state: ConnectionState) => void
  ) {}

  connect(): void {
    this.closedByCaller = false;
    this.onStateChange?.(this.attempts === 0 ? 'connecting' : 'reconnecting');

    try {
      this.socket = new WebSocket(socketUrl(this.runId));
    } catch {
      this.scheduleReconnect();
      return;
    }

    this.socket.onopen = () => {
      this.attempts = 0;
      this.onStateChange?.('open');
      this.startHeartbeat();
    };

    this.socket.onmessage = (message) => {
      try {
        const payload: RunEvent = JSON.parse(message.data);
        if (payload.event === 'pong') return;
        this.onEvent(payload);
      } catch {
        // Ignore frames that are not valid JSON.
      }
    };

    this.socket.onerror = () => {
      // onclose always follows, which is where reconnect is handled.
    };

    this.socket.onclose = () => {
      this.stopHeartbeat();
      if (this.closedByCaller) {
        this.onStateChange?.('closed');
        return;
      }
      this.scheduleReconnect();
    };
  }

  private startHeartbeat(): void {
    this.stopHeartbeat();
    this.pingTimer = window.setInterval(() => {
      if (this.socket?.readyState === WebSocket.OPEN) {
        this.socket.send('ping');
      }
    }, PING_INTERVAL_MS);
  }

  private stopHeartbeat(): void {
    if (this.pingTimer !== null) {
      window.clearInterval(this.pingTimer);
      this.pingTimer = null;
    }
  }

  private scheduleReconnect(): void {
    this.onStateChange?.('reconnecting');
    const delay = Math.min(
      BASE_RECONNECT_DELAY_MS * 2 ** this.attempts,
      MAX_RECONNECT_DELAY_MS
    );
    this.attempts += 1;
    this.reconnectTimer = window.setTimeout(() => this.connect(), delay);
  }

  close(): void {
    this.closedByCaller = true;
    this.stopHeartbeat();
    if (this.reconnectTimer !== null) {
      window.clearTimeout(this.reconnectTimer);
      this.reconnectTimer = null;
    }
    this.socket?.close();
    this.socket = null;
    this.onStateChange?.('closed');
  }
}

/** Convenience helper: open a socket and return its teardown function. */
export function subscribeToRun(
  runId: string,
  onEvent: (event: RunEvent) => void,
  onStateChange?: (state: ConnectionState) => void
): () => void {
  const socket = new RunSocket(runId, onEvent, onStateChange);
  socket.connect();
  return () => socket.close();
}
