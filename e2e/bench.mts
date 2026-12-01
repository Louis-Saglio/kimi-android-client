// End-to-end bench: a real Kimi Code server whose model is Moonshot's scripted
// fake model (packages/testkit), plus a small control API that the
// instrumented tests call from the emulator to script the model.
//
// Run through e2e/bench.sh, which installs the pinned versions first.
//
// Each test scripts the replies to ONE prompt, matched by a unique marker in
// the prompt's text, so tests do not depend on each other's order or leftovers.
//
// Control API (JSON, http://127.0.0.1:$KIMI_E2E_CONTROL_PORT, which the
// emulator reaches at 10.0.2.2):
//   GET  /bench                 -> { serverUrl, token, workspace, serverVersion }
//   POST /script                {match, steps: Step[]} -> {}
//   GET  /hold/<name>/reached   waits until the model stops at that hold point
//   POST /hold/<name>/release   lets the held reply continue
//   GET  /requests?match=<text> -> [{ index, lane, state }] model requests of that prompt
//
// Step (one model reply per step):
//   {"say": "text" | ["chunk", ...]}
//   {"think": "text", "say": "text"}          thinking, then text
//   {"bash": "command"}                       a Bash tool call
//   {"hold": "name", "after": n, "step": Step} stop the reply after n units
//   {"httpError": 503}
import { spawn, type ChildProcess } from 'node:child_process';
import { mkdir, mkdtemp, readFile, rm, writeFile } from 'node:fs/promises';
import { createServer, type IncomingMessage, type ServerResponse } from 'node:http';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';

const testkitDir = need('KIMI_E2E_TESTKIT');
const kimiBin = need('KIMI_E2E_KIMI');
const serverPort = Number(process.env.KIMI_E2E_SERVER_PORT ?? '58740');
const controlPort = Number(process.env.KIMI_E2E_CONTROL_PORT ?? '58741');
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
  if ('hold' in step) return tk.held(String(step.hold), toStep(step.step as Step), Number(step.after ?? 0));
  if ('bash' in step) return tk.bash(String(step.bash));
  if ('httpError' in step) return tk.httpError(Number(step.httpError));
  if ('think' in step) return tk.think(step.think as string, step.say === undefined ? undefined : tk.say(step.say as string));
  if ('say' in step) return tk.say(step.say as string | string[]);
  throw new Error(`unknown step ${JSON.stringify(step)}`);
}

const model = await tk.startFakeModel({ checkPromptCache: false });

const home = await mkdtemp(join(tmpdir(), 'kimi-e2e-'));
const dataDir = join(home, '.kimi-code');
const workspace = join(home, 'workspace');
await mkdir(dataDir, { recursive: true });
await mkdir(workspace, { recursive: true });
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
    '[models.testkit]',
    'provider = "testkit"',
    'model = "testkit-model"',
    'max_context_size = 262144',
    '',
  ].join('\n'),
);

const server: ChildProcess = spawn(
  kimiBin,
  ['web', '--port', String(serverPort), '--allowed-host', deviceHost, '--no-open'],
  {
    cwd: workspace,
    stdio: ['ignore', 'pipe', 'pipe'],
    env: {
      PATH: process.env.PATH,
      HOME: home,
      KIMI_CODE_HOME: dataDir,
      // Kimi's managed services (client configs, titles) answer 404 here.
      KIMI_CODE_BASE_URL: model.origin,
      KIMI_CODE_NO_AUTO_UPDATE: '1',
      KIMI_CODE_TRUST_WORKSPACE: '1',
    },
  },
);
let serverLog = '';
server.stdout?.on('data', (d) => (serverLog += d));
server.stderr?.on('data', (d) => (serverLog += d));
server.on('exit', (code) => {
  console.error(`kimi server exited (${code})\n${serverLog.slice(-2000)}`);
  void shutdown(1);
});

const token = await waitForToken();
const serverVersion = await serverVersionOf(token);

async function waitForToken(): Promise<string> {
  const deadline = Date.now() + 30_000;
  while (Date.now() < deadline) {
    try {
      const t = (await readFile(join(dataDir, 'server.token'), 'utf8')).trim();
      const r = await fetch(`http://127.0.0.1:${serverPort}/api/v1/meta`, { headers: { authorization: `Bearer ${t}` } });
      if (t && r.ok) return t;
    } catch {
      // not up yet
    }
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error(`kimi server did not come up\n${serverLog.slice(-2000)}`);
}

async function serverVersionOf(t: string): Promise<string> {
  const r = await fetch(`http://127.0.0.1:${serverPort}/api/v1/meta`, { headers: { authorization: `Bearer ${t}` } });
  const body = (await r.json()) as { data?: { version?: string; server_version?: string } };
  return body.data?.version ?? body.data?.server_version ?? 'unknown';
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
    if (req.method === 'GET' && url.pathname === '/bench') {
      send(res, 200, { serverUrl: `http://${deviceHost}:${serverPort}`, token, workspace, serverVersion });
    } else if (req.method === 'POST' && url.pathname === '/script') {
      const { match, steps } = await bodyOf(req);
      model.scriptFor(String(match), ...(steps as Step[]).map(toStep));
      send(res, 200, {});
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
        .filter((r: any) => String(r.firstUserText ?? '').includes(match))
        .map((r: any) => ({ index: r.index, lane: r.lane, state: r.state }));
      send(res, 200, requests);
    } else {
      send(res, 404, { error: `no route ${req.method} ${url.pathname}` });
    }
  } catch (e) {
    send(res, 500, { error: String((e as Error).message ?? e) });
  }
});
control.listen(controlPort, '127.0.0.1');

console.log(`BENCH_READY server=${serverVersion} serverPort=${serverPort} controlPort=${controlPort} workspace=${workspace}`);

let closing = false;
async function shutdown(code: number): Promise<void> {
  if (closing) return;
  closing = true;
  control.close();
  server.removeAllListeners('exit');
  server.kill('SIGTERM');
  await model.close().catch(() => {});
  const problems = model.problems();
  if (problems.length) console.error(`fake model problems:\n${problems.join('\n')}`);
  await rm(home, { recursive: true, force: true });
  process.exit(code);
}
process.on('SIGINT', () => void shutdown(0));
process.on('SIGTERM', () => void shutdown(0));
