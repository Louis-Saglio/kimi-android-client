// End-to-end bench: a real Kimi Code server whose model is Moonshot's scripted
// fake model (packages/testkit), plus a small control API that the
// instrumented tests call from the emulator to script the model and to set up
// server state.
//
// Run through e2e/bench.sh, which installs the pinned versions first.
//
// Each test scripts the replies to ONE prompt, matched by a unique marker in
// the prompt's text, so tests do not depend on each other's order or leftovers.
// A model request belongs to the latest scripted prompt of its conversation: the
// last user text holding a scripted marker (the longest one when several match).
// Tool-result follow-ups and server notifications (a background task ending)
// stay with that prompt; the next scripted prompt in the session starts its own
// script; a sub-agent's requests go to the marker in the prompt its Agent call
// gave it (script it as "<marker>-sub", say).
//
// The app reaches the server through a forwarding port ($KIMI_E2E_PROXY_PORT): it
// passes every request and WebSocket through unchanged, except the answers the
// control API asks it to drop.
//
// Control API (JSON, http://127.0.0.1:$KIMI_E2E_CONTROL_PORT, which the
// emulator reaches at 10.0.2.2):
//   GET  /bench                 -> { serverUrl, token, workspace, serverVersion }
//                               serverUrl is the forwarding port
//   POST /drop                  {method, path, refuse?} -> {} from now on, every request
//                               with that method whose path ends with `path` reaches the
//                               server, and once the server has answered, its connection
//                               is cut instead of the answer being passed on; with
//                               refuse: true its connection is cut before it reaches the
//                               server
//   GET  /drop                  -> {dropped} the requests cut so far
//   POST /drop/stop             -> {dropped} passes requests again; dropped counts the
//                               requests cut
//   POST /script                {match, steps: Step[]} -> {}
//   POST /session               {title?, cwd?, permissionMode?, planMode?, worktreeBranch?,
//                               prompts?: string[]} -> {id, cwd}
//                               creates a session through the server's API (in a new
//                               worktree made from worktreeBranch, without waiting for
//                               its setup) and runs each prompt to the end of its turn
//                               (script the prompts first)
//   POST /session/<id>/prompt   {text} -> {} sends a prompt without waiting, as
//                               another client (the web UI) would
//   POST /session/<id>/<action> archive | restore | delete | cancel, as another client would
//   POST /session/<id>/title    {title} -> {} renames the session, as another client would
//   POST /session/<id>/compact  compacts the session's context and waits until the
//                               compaction's system turn is in its conversation
//   GET  /session/<id>/agent    -> {model, thinking, permissionMode, swarmMode} the main
//                               agent's settings, from the `agent` frame a new
//                               WebSocket subscribe brings, as another client opening
//                               the session would read them
//   GET  /session/<id>/worktree waits until the session's worktree setup is ready
//                               -> {path, branch}
//   GET  /worktree?repo=<dir>&path=<path>&branch=<name>
//                               -> {directory, branch} whether the worktree directory
//                               and the branch of the repository still exist
//   GET  /session/<id>/approval waits until the session has a pending approval
//                               -> {interactionId, action}
//   POST /session/<id>/approval {decision?: "approved" | "rejected"} answers the
//                               session's pending approval (waiting for one), as
//                               another client would -> {interactionId}
//   POST /dir                   {name, git?, holdCheckout?, failCheckout?} -> {path}
//                               creates a directory (a workspace); with git: true, a git
//                               repository on branch main holding one commit. With
//                               holdCheckout: true, every checkout in it (the server's
//                               `git worktree add`) waits until the directory <path>-go
//                               exists: POST /dir {name: "<name>-go"} releases it (it
//                               gives up after 120 s or once <path> is gone). With
//                               failCheckout: true, every checkout then fails, printing
//                               "bench: checkout refused", until the directory
//                               <path>-fixed exists
//   GET  /answered?since=<n>    -> {answered: ["METHOD /path", ...], total} the requests
//                               the forwarding port answered, in the order their answers
//                               ended, from the n-th on
//   POST /workspaces            {count} -> {} makes sure the server holds that many filler
//                               workspaces, one session each; the ones a previous call
//                               made are kept, not made again
//   GET  /listed?cwd=<root>[&grouped=true]
//                               -> {count} sessions of that workspace root in the first
//                               page of GET /api/v1/sessions (grouped: of its
//                               view=by_workspace answer)
//   POST /config                {defaultModel} -> {} changes the server's default model
//                               (a model alias of the config below), as another
//                               client would
//   POST /restart               {removeModels?: string[], sessionIndex?: boolean} -> {}
//                               restarts the server with those model aliases left out
//                               of its config (none: the full config) and, with
//                               sessionIndex, the server's default session index (see
//                               writeConfig), once it answers again
//   GET  /hold/<name>/reached   waits until the model stops at that hold point
//   POST /hold/<name>/release   lets the held reply continue
//   GET  /requests?match=<text> -> model requests of that prompt, oldest first:
//                               [{ index, lane, state, model, tools, toolResult, userTexts, options }]
//                               toolResult: the last tool result the model got;
//                               userTexts: user texts since its last reply (steers);
//                               options: the request body without messages/tools
//                               (thinking, reasoning effort…)
//
// Step (one model reply per step):
//   {"say": "text" | ["chunk", ...]}
//   {"think": "text", "say": "text"}          thinking, then text
//   {"bash": "command"}                       a Bash tool call
//   {"call": "ToolName", "args": {...}}       any tool call
//   {"reply": [Step, ...]}                    several parts in one reply (text + calls)
//   {"hold": "name", "after": n, "step": Step} stop the reply after n units
//   {"httpError": 503}
//   {"usage": {input, output, cacheRead?}, "step": Step} reports that token usage
import { execFile, spawn, type ChildProcess } from 'node:child_process';
import { mkdir, mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { createServer, request as httpRequest, type IncomingMessage, type ServerResponse } from 'node:http';
import { connect } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { promisify } from 'node:util';

const testkitDir = need('KIMI_E2E_TESTKIT');
const kimiBin = need('KIMI_E2E_KIMI');
const serverPort = Number(process.env.KIMI_E2E_SERVER_PORT ?? '58740');
const controlPort = Number(process.env.KIMI_E2E_CONTROL_PORT ?? '58741');
const proxyPort = Number(process.env.KIMI_E2E_PROXY_PORT ?? '58742');
// How the emulator reaches this machine's loopback interface.
const deviceHost = process.env.KIMI_E2E_DEVICE_HOST ?? '10.0.2.2';

const tk = await import(pathToFileURL(join(testkitDir, 'src/model/index.ts')).href);

function need(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error(`${name} is not set; run e2e/bench.sh`);
  return value;
}

type Step = Record<string, unknown>;

function toStep(step: Step): unknown {
  if ('usage' in step) return tk.withUsage(step.usage as Record<string, number>, toStep(step.step as Step));
  if ('hold' in step) return tk.held(String(step.hold), toStep(step.step as Step), Number(step.after ?? 0));
  if ('reply' in step) return tk.reply(...(step.reply as Step[]).map(toStep));
  if ('call' in step) return tk.call(String(step.call), (step.args ?? {}) as Record<string, unknown>);
  if ('bash' in step) return tk.bash(String(step.bash));
  if ('httpError' in step) return tk.httpError(Number(step.httpError));
  if ('think' in step) return tk.think(step.think as string, step.say === undefined ? undefined : tk.say(step.say as string));
  if ('say' in step) return tk.say(step.say as string | string[]);
  throw new Error(`unknown step ${JSON.stringify(step)}`);
}

// The server moves to the next free port when its own is taken, which the tests
// would never find: fail clearly instead (usually a bench left running).
for (const port of [serverPort, controlPort, proxyPort]) {
  await new Promise<void>((resolve, reject) => {
    const probe = createServer();
    probe.once('error', () => reject(new Error(`port ${port} is in use (another bench still running?)`)));
    probe.listen(port, '127.0.0.1', () => probe.close(() => resolve()));
  });
}

const model = await tk.startFakeModel({ checkPromptCache: false });

/** The user texts of the request's conversation, reminders stripped, oldest first. */
function userTexts(request: { texts(role: string): readonly string[] }): string[] {
  return request.texts('user').map((t) => tk.withoutReminders(t)).filter((t: string) => t !== '');
}

/** The latest prompt of the request's conversation (the last non-empty user text). */
function latestPrompt(request: { texts(role: string): readonly string[] }): string {
  return userTexts(request).at(-1) ?? '';
}

const scripts = new Map<string, any>();

/** The marker the request belongs to: see the routing rule at the top. */
function markerOf(request: { texts(role: string): readonly string[] }): string | undefined {
  for (const text of userTexts(request).reverse()) {
    const matching = [...scripts.keys()].filter((marker) => text.includes(marker));
    if (matching.length > 0) return matching.reduce((a, b) => (b.length > a.length ? b : a));
  }
  return undefined;
}

function script(marker: string, steps: Step[]): void {
  let lane = scripts.get(marker);
  if (!lane) {
    lane = model.route(`prompt ${marker}`, (request: any) => markerOf(request) === marker);
    scripts.set(marker, lane);
  }
  lane.script(...steps.map(toStep));
}

// The client configs the managed service distributes, shaped like the live ones. Their
// rules gate only sessions that already have a message ("old"), so a scenario that
// picks in a fresh session meets no confirmation.
const clientConfigs: Record<string, unknown> = {
  model_switch_confirm: {
    enable: true,
    rules: [
      {
        from: '*',
        to: ['testkit-think-model'],
        session_type: 'old',
        hint: { en: 'Switching to Testkit Thinking in this session may affect output quality' },
        warning: { en: 'Testkit Thinking consumes about 2x the tokens' },
      },
    ],
  },
  effort_switch_confirm: {
    descriptions: {
      enable: true,
      items: {
        low: { en: 'Light reasoning for simple tasks' },
        high: { en: 'Deeper reasoning for complex tasks' },
      },
    },
    confirm: {
      enable: true,
      rules: [
        {
          from: '*',
          to: '*',
          session_type: 'old',
          hint: { en: 'Switching thinking effort may invalidate the current prompt cache' },
        },
      ],
    },
  },
};

// Kimi's managed services. The server asks for a client config with
// POST /client_configs {"name"}; everything else (session titles, feedback) answers
// 404, which reads as "not configured", as on a server without a Kimi account.
const services = createServer(async (req, res) => {
  if (req.method === 'POST' && req.url === '/client_configs') {
    const { name } = await bodyOf(req);
    if (typeof name === 'string' && name in clientConfigs) {
      res.writeHead(200, { 'content-type': 'application/json' });
      res.end(JSON.stringify({ name, config: clientConfigs[name] }));
      return;
    }
  } else {
    req.resume();
  }
  res.writeHead(404, { 'content-type': 'application/json' });
  res.end('{"error":"not available on the bench"}');
});
await new Promise<void>((resolve) => services.listen(0, '127.0.0.1', () => resolve()));
const servicesUrl = `http://127.0.0.1:${(services.address() as { port: number }).port}`;

const home = await mkdtemp(join(tmpdir(), 'kimi-e2e-'));
const dataDir = join(home, '.kimi-code');
const workspace = join(home, 'workspace');
await mkdir(dataDir, { recursive: true });
await mkdir(workspace, { recursive: true });
// The model aliases of the server's config; a restart can leave some out.
const modelSections: Record<string, string[]> = {
  testkit: ['provider = "testkit"', 'model = "testkit-model"', 'max_context_size = 262144'],
  // A second model, with thinking efforts, for the model and effort pickers.
  'testkit-think': [
    'provider = "testkit"',
    'model = "testkit-think-model"',
    'display_name = "Testkit Thinking"',
    'max_context_size = 131072',
    'capabilities = ["thinking"]',
    'support_efforts = ["low", "high"]',
    'default_effort = "low"',
  ],
};

async function writeConfig(removedModels: string[], sessionIndex: boolean): Promise<void> {
  const models = Object.entries(modelSections)
    .filter(([alias]) => !removedModels.includes(alias))
    .flatMap(([alias, lines]) => [`[models.${alias}]`, ...lines, '']);
  await writeFile(
    join(dataDir, 'config.toml'),
    [
      'default_model = "testkit"',
      '',
      '[providers.testkit]',
      'type = "kimi"',
      `base_url = "${model.baseUrl}"`,
      'api_key = "testkit-key"',
      '',
      ...models,
      // The session index read model re-indexes when a workspace appears and can drop the
      // new workspace's session from GET /api/v1/sessions until its next reconciliation
      // (up to a minute). Without it the list reads the session files. The server's
      // default is the index; the bench runs without it unless a scenario asks.
      '[database]',
      `base = ${sessionIndex}`,
      '',
    ].join('\n'),
  );
}
await writeConfig([], false);

let serverLog = '';

// Git runs with the server's HOME, so the machine's own git config (signing, hooks) stays out.
function gitIn(path: string) {
  return (...args: string[]) =>
    promisify(execFile)('git', ['-c', 'user.name=bench', '-c', 'user.email=bench@example.com', ...args], {
      cwd: path,
      env: { PATH: process.env.PATH, HOME: home, GIT_CONFIG_NOSYSTEM: '1' },
    });
}

async function initRepository(path: string, holdCheckout: boolean, failCheckout: boolean): Promise<void> {
  const git = gitIn(path);
  await git('init', '--initial-branch=main');
  await writeFile(join(path, 'README.md'), 'bench repository\n');
  await git('add', 'README.md');
  await git('commit', '-m', 'initial commit');
  if (!holdCheckout && !failCheckout) return;
  // `git worktree add` exits with the post-checkout hook's status.
  const lines = ['#!/bin/sh'];
  if (holdCheckout) {
    // Bounded, so a scenario that fails before releasing it leaves no loop behind.
    lines.push(
      'end=$(($(date +%s) + 120))',
      `while [ ! -d '${path}-go' ] && [ -d '${path}' ] && [ "$(date +%s)" -lt "$end" ]; do sleep 0.1; done`,
    );
  }
  if (failCheckout) {
    lines.push(`if [ ! -d '${path}-fixed' ]; then echo 'bench: checkout refused' >&2; exit 1; fi`);
  }
  await writeFile(join(path, '.git', 'hooks', 'post-checkout'), [...lines, ''].join('\n'), { mode: 0o755 });
}

function startServer(): ChildProcess {
  const child = spawn(
    kimiBin,
    ['web', '--port', String(serverPort), '--allowed-host', deviceHost, '--no-open'],
    {
      cwd: workspace,
      stdio: ['ignore', 'pipe', 'pipe'],
      env: {
        PATH: process.env.PATH,
        HOME: home,
        KIMI_CODE_HOME: dataDir,
        KIMI_CODE_BASE_URL: servicesUrl,
        KIMI_CODE_NO_AUTO_UPDATE: '1',
        KIMI_CODE_TRUST_WORKSPACE: '1',
        // Off by default; on here so the search screens have something to find.
        KIMI_CODE_GLOBAL_SEARCH: '1',
      },
    },
  );
  child.stdout?.on('data', (d) => (serverLog += d));
  child.stderr?.on('data', (d) => (serverLog += d));
  child.on('exit', (code) => {
    console.error(`kimi server exited (${code})\n${serverLog.slice(-2000)}`);
    void shutdown(1);
  });
  return child;
}


/** "METHOD /path" of every request the forwarding port answered, in answer order. */
const answered: string[] = [];

/** The requests whose answer the forwarding port drops, or that it refuses, while armed. */
let dropRule: { method: string; path: string; refuse: boolean; dropped: number } | undefined;

// The port the app talks to. A request reaches the server even when its answer is
// dropped: the answer is lost on the way back, as on a mobile network. A refused
// request never reaches it.
const proxy = createServer((req, res) => {
  const path = (req.url ?? '/').split('?')[0];
  const drop = dropRule !== undefined && req.method === dropRule.method && path.endsWith(dropRule.path) ? dropRule : undefined;
  if (drop?.refuse) {
    drop.dropped++;
    req.socket.destroy();
    return;
  }
  const upstream = httpRequest(
    { host: '127.0.0.1', port: serverPort, method: req.method, path: req.url, headers: req.headers },
    (answer) => {
      if (drop) {
        answer.resume();
        answer.on('end', () => {
          drop.dropped++;
          req.socket.destroy();
        });
        return;
      }
      res.writeHead(answer.statusCode ?? 502, answer.rawHeaders);
      res.on('finish', () => answered.push(`${req.method} ${path}`));
      answer.pipe(res);
    },
  );
  upstream.on('error', () => req.socket.destroy());
  req.pipe(upstream);
});
proxy.on('upgrade', (req, socket, head) => {
  const upstream = connect(serverPort, '127.0.0.1', () => {
    const lines = [`${req.method} ${req.url} HTTP/${req.httpVersion}`];
    for (let i = 0; i < req.rawHeaders.length; i += 2) lines.push(`${req.rawHeaders[i]}: ${req.rawHeaders[i + 1]}`);
    upstream.write(lines.join('\r\n') + '\r\n\r\n');
    if (head.length > 0) upstream.write(head);
    upstream.pipe(socket);
    socket.pipe(upstream);
  });
  upstream.on('error', () => socket.destroy());
  socket.on('error', () => upstream.destroy());
  upstream.on('close', () => socket.destroy());
  socket.on('close', () => upstream.destroy());
});
proxy.listen(proxyPort, '127.0.0.1');

let server = startServer();
let token = await waitForToken();
const meta = await api('GET', '/api/v1/meta');
const serverVersion = String(meta?.version ?? meta?.server_version ?? 'unknown');

/** Stops the server, rewrites its config without [removedModels] and with or without the
 * session index, and starts it again on the same port and data directory, so clients keep
 * their sessions and token. */
async function restartServer(removedModels: string[], sessionIndex: boolean): Promise<void> {
  const stopping = server;
  stopping.removeAllListeners('exit');
  const exited = new Promise<void>((resolve) => stopping.once('exit', () => resolve()));
  stopping.kill('SIGTERM');
  // An open WebSocket keeps the server from exiting on SIGTERM.
  const killer = setTimeout(() => stopping.kill('SIGKILL'), 3_000);
  await exited;
  clearTimeout(killer);
  await writeConfig(removedModels, sessionIndex);
  server = startServer();
  token = await waitForToken();
}

async function waitForToken(): Promise<string> {
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    try {
      const t = (await readFile(join(dataDir, 'server.token'), 'utf8')).trim();
      const r = await fetch(`http://127.0.0.1:${serverPort}/api/v1/meta`, { headers: { authorization: 'Bearer ' + t } });
      if (t && r.ok) return t;
    } catch {
      // not up yet
    }
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error(`kimi server did not come up\n${serverLog.slice(-2000)}`);
}

/** The server's REST API; returns the envelope's `data`, throws on an error code. */
async function api(method: string, path: string, body?: unknown): Promise<any> {
  const r = await fetch(`http://127.0.0.1:${serverPort}${path}`, {
    method,
    headers: { authorization: 'Bearer ' + token, 'content-type': 'application/json; charset=utf-8' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const envelope = (await r.json()) as { code?: number; data?: unknown };
  if (!r.ok || (envelope.code ?? 0) !== 0) throw new Error(`${method} ${path} -> ${r.status} ${JSON.stringify(envelope)}`);
  return envelope.data;
}

async function sendPrompt(id: string, text: string): Promise<void> {
  await api('POST', `/api/v1/sessions/${id}/prompts`, { content: [{ type: 'text', text }], model: 'testkit' });
}

/** Sends a prompt and waits until its turn has ended. */
async function runTurn(id: string, text: string): Promise<void> {
  await sendPrompt(id, text);
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    const answered = model.requests().some((r: any) => latestPrompt(r).includes(text) && r.state === 'finished');
    if (answered && (await api('GET', `/api/v1/sessions/${id}`)).activity !== 'turn') return;
    await new Promise((r) => setTimeout(r, 50));
  }
  throw new Error(`the turn of "${text}" did not end`);
}

/** Waits until the worktree setup of the session is ready; answers its directory and branch. */
async function readyWorktree(id: string): Promise<{ path: string; branch: string }> {
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    const { worktree } = await api('GET', `/api/v1/sessions/${id}`);
    if (worktree?.setup?.status === 'ready') return { path: worktree.path, branch: worktree.branch };
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error(`the worktree of ${id} did not get ready`);
}

/** Whether the worktree directory [path] and the branch [branch] of the repository [repo] exist. */
async function worktreeState(repo: string, path: string, branch: string): Promise<{ directory: boolean; branch: boolean }> {
  const directory = await stat(path).then(() => true, () => false);
  const hasBranch = await gitIn(repo)('rev-parse', '--verify', '--quiet', `refs/heads/${branch}`).then(() => true, () => false);
  return { directory, branch: hasBranch };
}

async function systemTurns(id: string): Promise<number> {
  const { turns } = await api('GET', `/api/v1/sessions/${id}/agents/main/turns?page_size=200`);
  return (turns as any[]).filter((t) => t.kind === 'system').length;
}

/** Compacts the session and waits until the compaction's system turn is recorded. */
async function compact(id: string): Promise<void> {
  const before = await systemTurns(id);
  await api('POST', `/api/v1/sessions/${id}:compact`, {});
  const deadline = Date.now() + 20_000;
  while (Date.now() < deadline) {
    if ((await systemTurns(id)) > before) return;
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error(`the compaction of session ${id} did not end`);
}

/** The main agent's settings as a client opening the session reads them: the first
 * `agent` frame after a subscribe on a new connection. */
async function agentState(id: string): Promise<Record<string, unknown>> {
  const ws = new WebSocket(`ws://127.0.0.1:${serverPort}/api/v1/ws?client_id=bench_${Date.now()}`, {
    headers: { authorization: 'Bearer ' + token },
  } as any);
  try {
    return await new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error(`no agent frame for session ${id}`)), 10_000);
      ws.onerror = () => reject(new Error(`the WebSocket for session ${id} failed`));
      ws.onopen = () => ws.send(JSON.stringify({ type: 'subscribe', request_id: 'bench', session_id: id, agent_ids: ['main'] }));
      ws.onmessage = (event) => {
        const frame = JSON.parse(String(event.data));
        if (frame.type === 'ping') ws.send(JSON.stringify({ type: 'pong' }));
        if (frame.type !== 'agent' || frame.agent_id !== 'main') return;
        clearTimeout(timer);
        resolve({
          model: frame.model ?? null,
          thinking: frame.thinking ?? null,
          permissionMode: frame.permission_mode ?? null,
          swarmMode: frame.swarm_mode ?? null,
        });
      };
    });
  } finally {
    ws.close();
  }
}

/** The session's oldest pending approval, once there is one. */
async function pendingApproval(id: string): Promise<{ interaction_id: string; request: { action: string } }> {
  const deadline = Date.now() + 20_000;
  while (Date.now() < deadline) {
    const { items } = await api('GET', `/api/v1/sessions/${id}/interactions`);
    const approval = (items as any[]).find((i) => i.kind === 'approval');
    if (approval) return approval;
    await new Promise((r) => setTimeout(r, 100));
  }
  throw new Error(`session ${id} has no pending approval`);
}

function send(res: ServerResponse, status: number, body: unknown): void {
  res.writeHead(status, { 'content-type': 'application/json' });
  res.end(JSON.stringify(body));
}

async function bodyOf(req: IncomingMessage): Promise<any> {
  let text = '';
  for await (const chunk of req) text += chunk;
  return text ? JSON.parse(text) : {};
}

const control = createServer(async (req, res) => {
  try {
    const url = new URL(req.url ?? '/', 'http://bench');
    const hold = url.pathname.match(/^\/hold\/([^/]+)\/(reached|release)$/);
    const prompt = url.pathname.match(/^\/session\/([^/]+)\/prompt$/);
    const action = url.pathname.match(/^\/session\/([^/]+)\/(archive|restore|delete|cancel)$/);
    const approval = url.pathname.match(/^\/session\/([^/]+)\/approval$/);
    const agent = url.pathname.match(/^\/session\/([^/]+)\/agent$/);
    const compaction = url.pathname.match(/^\/session\/([^/]+)\/compact$/);
    const rename = url.pathname.match(/^\/session\/([^/]+)\/title$/);
    const worktree = url.pathname.match(/^\/session\/([^/]+)\/worktree$/);
    if (req.method === 'GET' && url.pathname === '/bench') {
      send(res, 200, { serverUrl: `http://${deviceHost}:${proxyPort}`, token, workspace, serverVersion });
    } else if (req.method === 'POST' && url.pathname === '/drop') {
      const { method, path, refuse } = await bodyOf(req);
      dropRule = { method: String(method), path: String(path), refuse: refuse === true, dropped: 0 };
      send(res, 200, {});
    } else if (req.method === 'GET' && url.pathname === '/answered') {
      send(res, 200, { answered: answered.slice(Number(url.searchParams.get('since') ?? '0')), total: answered.length });
    } else if (req.method === 'GET' && url.pathname === '/drop') {
      send(res, 200, { dropped: dropRule?.dropped ?? 0 });
    } else if (req.method === 'POST' && url.pathname === '/drop/stop') {
      send(res, 200, { dropped: dropRule?.dropped ?? 0 });
      dropRule = undefined;
    } else if (req.method === 'POST' && url.pathname === '/script') {
      const { match, steps } = await bodyOf(req);
      script(String(match), steps as Step[]);
      send(res, 200, {});
    } else if (req.method === 'POST' && url.pathname === '/session') {
      const { title, cwd, prompts, permissionMode, planMode, worktreeBranch } = await bodyOf(req);
      const root = cwd ?? workspace;
      const session = await api('POST', '/api/v1/sessions', {
        workspace_root: root,
        ...(title ? { title } : {}),
        ...(worktreeBranch ? { worktree: { source_branch: String(worktreeBranch) } } : {}),
      });
      if (permissionMode || planMode) {
        await api('POST', `/api/v1/sessions/${session.id}/profile`, {
          agent_config: { ...(permissionMode ? { permission_mode: permissionMode } : {}), ...(planMode ? { plan_mode: true } : {}) },
        });
      }
      for (const text of (prompts ?? []) as string[]) await runTurn(session.id, text);
      send(res, 200, { id: session.id, cwd: root });
    } else if (prompt && req.method === 'POST') {
      const { text } = await bodyOf(req);
      await sendPrompt(decodeURIComponent(prompt[1]), String(text));
      send(res, 200, {});
    } else if (action && req.method === 'POST') {
      await api('POST', `/api/v1/sessions/${decodeURIComponent(action[1])}:${action[2]}`, {});
      send(res, 200, {});
    } else if (rename && req.method === 'POST') {
      const { title } = await bodyOf(req);
      await api('POST', `/api/v1/sessions/${decodeURIComponent(rename[1])}/profile`, { title: String(title) });
      send(res, 200, {});
    } else if (compaction && req.method === 'POST') {
      await compact(decodeURIComponent(compaction[1]));
      send(res, 200, {});
    } else if (worktree && req.method === 'GET') {
      send(res, 200, await readyWorktree(decodeURIComponent(worktree[1])));
    } else if (req.method === 'GET' && url.pathname === '/worktree') {
      const q = (name: string) => url.searchParams.get(name) ?? '';
      send(res, 200, await worktreeState(q('repo'), q('path'), q('branch')));
    } else if (agent && req.method === 'GET') {
      send(res, 200, await agentState(decodeURIComponent(agent[1])));
    } else if (approval && req.method === 'GET') {
      const pending = await pendingApproval(decodeURIComponent(approval[1]));
      send(res, 200, { interactionId: pending.interaction_id, action: pending.request.action });
    } else if (approval && req.method === 'POST') {
      const id = decodeURIComponent(approval[1]);
      const { decision } = await bodyOf(req);
      const pending = await pendingApproval(id);
      await api('POST', `/api/v1/sessions/${id}/interactions/${pending.interaction_id}`, {
        kind: 'approval',
        decision: decision ?? 'approved',
      });
      send(res, 200, { interactionId: pending.interaction_id });
    } else if (req.method === 'POST' && url.pathname === '/config') {
      const { defaultModel } = await bodyOf(req);
      await api('POST', '/api/v1/config', { default_model: String(defaultModel) });
      send(res, 200, {});
    } else if (req.method === 'POST' && url.pathname === '/restart') {
      const { removeModels, sessionIndex } = await bodyOf(req);
      await restartServer(((removeModels ?? []) as unknown[]).map(String), sessionIndex === true);
      send(res, 200, {});
    } else if (req.method === 'POST' && url.pathname === '/dir') {
      const { name, git, holdCheckout, failCheckout } = await bodyOf(req);
      const path = join(home, String(name).replace(/[^A-Za-z0-9._-]/g, '_'));
      await mkdir(path, { recursive: true });
      if (git === true) await initRepository(path, holdCheckout === true, failCheckout === true);
      send(res, 200, { path });
    } else if (req.method === 'POST' && url.pathname === '/workspaces') {
      const { count } = await bodyOf(req);
      for (let i = 0; i < Number(count); i++) {
        const path = join(home, `filler-workspace-${i}`);
        // mkdir answers undefined for a directory that already exists: its workspace does too.
        if ((await mkdir(path, { recursive: true })) !== undefined) {
          await api('POST', '/api/v1/sessions', { workspace_root: path });
        }
      }
      send(res, 200, {});
    } else if (req.method === 'GET' && url.pathname === '/listed') {
      const root = url.searchParams.get('cwd') ?? '';
      const listed: any[] =
        url.searchParams.get('grouped') === 'true'
          ? ((await api('GET', '/api/v1/sessions?view=by_workspace')).groups as any[]).flatMap((g) => g.sessions)
          : (await api('GET', '/api/v1/sessions')).items;
      send(res, 200, { count: listed.filter((s) => (s.workspace_root ?? s.cwd) === root).length });
    } else if (hold && req.method === 'GET' && hold[2] === 'reached') {
      await model.hold(decodeURIComponent(hold[1])).reached({ timeoutMs: 20_000 });
      send(res, 200, {});
    } else if (hold && req.method === 'POST' && hold[2] === 'release') {
      model.hold(decodeURIComponent(hold[1])).release();
      send(res, 200, {});
    } else if (req.method === 'GET' && url.pathname === '/requests') {
      const match = url.searchParams.get('match') ?? '';
      const requests = model
        .requests()
        .filter((r: any) => (scripts.has(match) ? markerOf(r) === match : latestPrompt(r).includes(match)))
        .map((r: any) => {
          const tool = r.view.messages.filter((m: any) => m.role === 'tool').at(-1);
          const { messages: _m, tools: _t, ...options } = (r.body ?? {}) as Record<string, unknown>;
          return {
            index: r.index,
            lane: r.lane,
            state: r.state,
            model: r.view.model ?? null,
            tools: r.tools,
            toolResult: tool?.text ?? null,
            userTexts: r.userTextsSinceReply.map((t: string) => tk.withoutReminders(t)).filter((t: string) => t !== ''),
            // In plan mode, the plan file the server told the model to write.
            planFile: [r.view.system, ...r.texts('user')].join('\n').match(/\/[^\s"'`<>]*\/plans\/[^\s"'`<>]+\.md/)?.[0] ?? null,
            options,
          };
        });
      send(res, 200, requests);
    } else {
      send(res, 404, { error: `no route ${req.method} ${url.pathname}` });
    }
  } catch (e) {
    send(res, 500, { error: String((e as Error).message ?? e) });
  }
});
control.listen(controlPort, '127.0.0.1');

console.log(`BENCH_READY server=${serverVersion} serverPort=${serverPort} proxyPort=${proxyPort} controlPort=${controlPort} workspace=${workspace}`);

let closing = false;
async function shutdown(code: number): Promise<void> {
  if (closing) return;
  closing = true;
  control.close();
  proxy.close();
  services.close();
  server.removeAllListeners('exit');
  server.kill('SIGTERM');
  // What the model received, for the run report (bench.log): one line per request.
  for (const r of model.requests() as any[]) {
    const tool = r.view.messages.filter((m: any) => m.role === 'tool').at(-1);
    console.log(`request #${r.index} [${r.lane}] ${r.state} prompt=${JSON.stringify(latestPrompt(r).slice(0, 80))}` +
      (tool ? ` toolResult=${JSON.stringify(String(tool.text).slice(0, 300))}` : ''));
  }
  await model.close().catch(() => {});
  const problems = model.problems();
  if (problems.length) console.error(`fake model problems:\n${problems.join('\n')}`);
  await rm(home, { recursive: true, force: true });
  process.exit(code);
}
process.on('SIGINT', () => void shutdown(0));
process.on('SIGTERM', () => void shutdown(0));
