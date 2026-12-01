#!/usr/bin/env python3
"""Run the end-to-end suite: the bench (a real Kimi Code server whose model is
Moonshot's scripted fake model), the app build, a headless emulator and the
instrumented scenarios. One run at a time per machine.

  e2e/run.py                          this checkout, uncommitted changes included
  e2e/run.py --class <FQCN>[#method]  some scenarios (comma-separated)
  e2e/run.py --ref <branch|tag|sha>   a clean build of a commit, in a temporary worktree

Last stdout line: RESULT=pass|fail|infra-error REPORT_DIR=<path>
Exit codes: 0 pass, 1 test or build failure, 2 infra error, 3 machine busy.

Settings come from the environment or from the gitignored e2e/local.env
(KEY=VALUE lines); every one has a default:
  ANDROID_HOME              Android SDK (default ~/Android/Sdk)
  KIMI_E2E_STATE            cache: server, testkit, AVD, reports (default ~/.cache/kimi-android-e2e)
  KIMI_E2E_SYSTEM_IMAGE     emulator image, installed on first use
  KIMI_E2E_GPU              host | swiftshader_indirect (default: host when a display is reachable)
  KIMI_E2E_MAX_BUSY_CPUS    wait until at most this many CPUs are busy, measured over 2 s (default: half)
  KIMI_E2E_MIN_FREE_GB      ... and this much RAM is available (default 6)
  KIMI_E2E_WAIT             seconds to wait for both before giving up with exit 3 (default 900)
  KIMI_E2E_EMULATOR_CPU     systemd CPUQuota of the emulator, when systemd-run exists (default 400%)
  KIMI_E2E_EMULATOR_MEM     systemd MemoryMax of the emulator (default 8G)
  KIMI_E2E_EMULATOR_PORT    emulator console port (default 5584)
  KIMI_E2E_SERVER_PORT, KIMI_E2E_CONTROL_PORT   bench ports (default 58740, 58741)
"""
import argparse
import datetime
import fcntl
import glob
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
APP_ID = "fr.louissaglio.kimi.android"
TEST_RUNNER = f"{APP_ID}.test/androidx.test.runner.AndroidJUnitRunner"
AVD_NAME = "kimi-e2e"
SNAPSHOT = "clean"
REPORT_RETENTION_DAYS = 14


def load_local_env():
    path = os.path.join(REPO, "e2e", "local.env")
    if not os.path.exists(path):
        return
    for line in open(path):
        line = line.strip()
        if line and not line.startswith("#") and "=" in line:
            key, value = line.removeprefix("export ").split("=", 1)
            os.environ.setdefault(key.strip(), os.path.expandvars(value.strip().strip("'\"")))


load_local_env()
HOME = os.path.expanduser("~")
SDK = os.environ.get("ANDROID_HOME") or f"{HOME}/Android/Sdk"
STATE = os.environ.get("KIMI_E2E_STATE") or f"{os.environ.get('XDG_CACHE_HOME', HOME + '/.cache')}/kimi-android-e2e"
SYSTEM_IMAGE = os.environ.get("KIMI_E2E_SYSTEM_IMAGE", "system-images;android-36;google_apis;x86_64")
EMU_PORT = int(os.environ.get("KIMI_E2E_EMULATOR_PORT", "5584"))
SERIAL = f"emulator-{EMU_PORT}"
SERVER_PORT = os.environ.get("KIMI_E2E_SERVER_PORT", "58740")
CONTROL_PORT = os.environ.get("KIMI_E2E_CONTROL_PORT", "58741")
AVD_HOME = f"{STATE}/avd"

PROCS = []
REPORT_DIR = None
T0 = time.time()


class Busy(Exception):
    pass


class Infra(Exception):
    pass


class BuildFailed(Exception):
    pass


def log(msg):
    line = f"[{datetime.datetime.now():%H:%M:%S}] {msg}"
    print(line, file=sys.stderr, flush=True)
    if REPORT_DIR:
        with open(f"{REPORT_DIR}/run.log", "a") as f:
            f.write(line + "\n")


def tool_env():
    env = dict(os.environ)
    env["ANDROID_HOME"] = env["ANDROID_SDK_ROOT"] = SDK
    env["ANDROID_AVD_HOME"] = AVD_HOME
    env["PATH"] = ":".join([f"{SDK}/platform-tools", f"{SDK}/emulator", f"{SDK}/cmdline-tools/latest/bin", env["PATH"]])
    return env


ENV = tool_env()


def capture(cmd, timeout=60, **kw):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, errors="replace", env=ENV, timeout=timeout, **kw)
        return r.returncode, r.stdout + r.stderr
    except (subprocess.TimeoutExpired, FileNotFoundError) as e:
        return 127, str(e)


def adb(*args, timeout=60):
    return capture(["adb", "-s", SERIAL, *args], timeout=timeout)


def spawn(cmd, logfile, env=None, cwd=None):
    """A long-lived child in its own process group, killed at the end of the run."""
    p = subprocess.Popen(cmd, stdout=open(logfile, "ab"), stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL,
                         env=env or ENV, cwd=cwd, start_new_session=True)
    PROCS.append(p)
    return p


def stop(p):
    for sig in (signal.SIGTERM, signal.SIGKILL):
        try:
            os.killpg(p.pid, sig)
            p.wait(timeout=15)
            break
        except (ProcessLookupError, PermissionError):
            break
        except subprocess.TimeoutExpired:
            continue
    if p in PROCS:
        PROCS.remove(p)


# ------------------------------------------------------------------ machine slot
def busy_cpus(sample_s=2.0):
    """CPUs in use right now, from /proc/stat over a short sample. Unlike the load average it does
    not lag behind (a previous run still weighs on the 1-minute load for a minute) nor count
    processes waiting on the disk."""
    def snap():
        v = [int(x) for x in open("/proc/stat").readline().split()[1:]]
        return sum(v), v[3] + v[4]          # total, idle + iowait
    t0, i0 = snap()
    time.sleep(sample_s)
    t1, i1 = snap()
    return (1 - (i1 - i0) / max(t1 - t0, 1)) * (os.cpu_count() or 1)


def wait_for_slot():
    """One run at a time; wait for idle CPUs and free RAM so the machine stays usable."""
    os.makedirs(STATE, exist_ok=True)
    lock = open(f"{STATE}/run.lock", "w")
    max_busy = float(os.environ.get("KIMI_E2E_MAX_BUSY_CPUS", (os.cpu_count() or 4) / 2))
    min_gb = float(os.environ.get("KIMI_E2E_MIN_FREE_GB", "6"))
    end = time.time() + int(os.environ.get("KIMI_E2E_WAIT", "900"))
    said = set()
    while True:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            why = "another run in progress"
        else:
            busy = busy_cpus()
            free = next(int(l.split()[1]) for l in open("/proc/meminfo") if l.startswith("MemAvailable:")) / 1048576
            if busy <= max_busy and free >= min_gb:
                return lock
            fcntl.flock(lock, fcntl.LOCK_UN)
            why = f"machine busy ({busy:.1f} CPUs busy, max {max_busy:.0f}; {free:.1f} GB free, min {min_gb:.0f})"
        if time.time() > end:
            raise Busy(why)
        if why[:10] not in said:
            log(f"waiting: {why}")
            said.add(why[:10])
        time.sleep(10)


# ------------------------------------------------------------------ build
def build(ref, work):
    """Build the app and test APKs; returns (app_apk, test_apk, sha or None)."""
    src, sha = REPO, None
    if ref:
        rc, out = capture(["git", "-C", REPO, "rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}"])
        if rc:
            raise Infra(f"unknown ref {ref} (fetch it first)")
        sha = out.strip()
        src = f"{work}/src"
        rc, out = capture(["git", "-C", REPO, "worktree", "add", "--detach", src, sha], timeout=300)
        if rc:
            raise Infra("git worktree add failed: " + out[-300:])
        log(f"ref {ref} -> {sha}, clean worktree {src}")
    log("building the app and test APKs")
    rc = subprocess.run(["nice", "-n", "10", "./gradlew", "--quiet", "--console=plain",
                         ":app:assembleDebug", ":app:assembleDebugAndroidTest"],
                        cwd=src, env=ENV, stdout=open(f"{REPORT_DIR}/gradle.log", "ab"),
                        stderr=subprocess.STDOUT).returncode
    if rc:
        return None, None, sha
    return (f"{src}/app/build/outputs/apk/debug/app-debug.apk",
            f"{src}/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk", sha)


# ------------------------------------------------------------------ bench
def start_bench():
    env = dict(ENV, KIMI_E2E_SERVER_PORT=SERVER_PORT, KIMI_E2E_CONTROL_PORT=CONTROL_PORT, KIMI_E2E_CACHE=STATE)
    logfile = f"{REPORT_DIR}/bench.log"
    p = spawn([f"{REPO}/e2e/bench.sh"], logfile, env=env)
    end = time.time() + 600       # the first run installs the server and the testkit
    while time.time() < end:
        text = open(logfile, errors="replace").read()
        m = re.search(r"^BENCH_READY .*$", text, re.M)
        if m:
            log(m.group(0))
            return p
        if p.poll() is not None:
            raise Infra("bench exited (see bench.log)")
        time.sleep(0.2)
    raise Infra("bench did not start (see bench.log)")


# ------------------------------------------------------------------ emulator
def ensure_avd():
    image_dir = os.path.join(SDK, *SYSTEM_IMAGE.split(";"))
    if not os.path.isdir(image_dir):
        log(f"installing {SYSTEM_IMAGE}")
        r = subprocess.run(["sdkmanager", "--install", SYSTEM_IMAGE], input="y\n" * 20, text=True,
                           capture_output=True, env=ENV, timeout=1800)
        if r.returncode:
            raise Infra("sdkmanager failed: " + (r.stdout + r.stderr)[-300:])
    if os.path.isdir(f"{AVD_HOME}/{AVD_NAME}.avd"):
        return
    os.makedirs(AVD_HOME, exist_ok=True)
    log(f"creating AVD {AVD_NAME} ({SYSTEM_IMAGE})")
    r = subprocess.run(["avdmanager", "create", "avd", "-n", AVD_NAME, "-k", SYSTEM_IMAGE, "-d", "pixel_7", "--force"],
                       input="no\n", capture_output=True, text=True, env=ENV)
    if r.returncode:
        raise Infra("avdmanager failed: " + (r.stdout + r.stderr)[-300:])
    cfg = f"{AVD_HOME}/{AVD_NAME}.avd/config.ini"
    text = open(cfg).read()
    for k, v in {"hw.ramSize": "3072", "hw.cpu.ncore": "4", "disk.dataPartition.size": "6G", "hw.keyboard": "yes",
                 "hw.audioInput": "no", "hw.camera.back": "none", "hw.camera.front": "none"}.items():
        text, n = re.subn(rf"^{re.escape(k)}\s*=.*$", f"{k}={v}", text, flags=re.M)
        if not n:
            text += f"\n{k}={v}"
    open(cfg, "w").write(text)


def gpu_mode():
    """The host GPU when a display is reachable (scenarios ~30% faster than SwiftShader), else SwiftShader.
    The host renderer needs the session's display even with -no-window."""
    forced = os.environ.get("KIMI_E2E_GPU")
    if forced:
        return forced
    return "host" if os.environ.get("DISPLAY") or os.environ.get("WAYLAND_DISPLAY") else "swiftshader_indirect"


def snapshot_key(gpu):
    """What the clean snapshot depends on; any change forces a cold boot that saves it again."""
    _, version = capture(["emulator", "-version"])
    cfg = open(f"{AVD_HOME}/{AVD_NAME}.avd/config.ini").read()
    return f"{version.splitlines()[0] if version else '?'}|{SYSTEM_IMAGE}|{gpu}|{hashlib.sha256(cfg.encode()).hexdigest()[:16]}"


def boot_emulator(gpu=None):
    if not os.access("/dev/kvm", os.R_OK | os.W_OK):
        raise Infra("no access to /dev/kvm")
    ensure_avd()
    capture(["adb", "start-server"])
    if SERIAL in capture(["adb", "devices"])[1]:
        raise Infra(f"{SERIAL} already running (leftover from another run?)")
    gpu = gpu or gpu_mode()
    key = snapshot_key(gpu)
    key_file = f"{AVD_HOME}/{AVD_NAME}.avd/{SNAPSHOT}.key"
    warm = (os.path.isdir(f"{AVD_HOME}/{AVD_NAME}.avd/snapshots/{SNAPSHOT}") and os.path.exists(key_file)
            and open(key_file).read() == key)
    cmd = ["emulator", "-avd", AVD_NAME, "-port", str(EMU_PORT), "-no-window", "-no-audio", "-no-boot-anim",
           "-no-metrics", "-gpu", gpu, "-netdelay", "none", "-netspeed", "full"]
    if warm:
        # A wiped, booted, configured device; never saved back, so every run starts from the same state.
        log(f"booting the emulator from the clean snapshot (gpu {gpu})")
        cmd += ["-snapshot", SNAPSHOT, "-no-snapshot-save"]
    else:
        log(f"cold-booting the emulator (gpu {gpu}); the clean snapshot will be saved")
        cmd += ["-wipe-data", "-no-snapshot-load", "-no-snapshot-save"]
    if shutil.which("systemd-run"):
        cmd = ["systemd-run", "--user", "--scope", "--quiet", "--collect",
               "-p", f"CPUQuota={os.environ.get('KIMI_E2E_EMULATOR_CPU', '400%')}",
               "-p", f"MemoryMax={os.environ.get('KIMI_E2E_EMULATOR_MEM', '8G')}", "--"] + cmd
    env = dict(ENV)
    if gpu != "host":
        env.pop("DISPLAY", None)
        env.pop("WAYLAND_DISPLAY", None)
    p = spawn(cmd, f"{REPORT_DIR}/emulator.log", env=env)
    end = time.time() + 300
    while True:
        if time.time() > end:
            raise Infra("emulator boot timeout")
        if p.poll() is not None:
            raise Infra(f"emulator exited ({p.returncode}, see emulator.log)")
        if gpu == "host" and "Could not start renderer" in open(f"{REPORT_DIR}/emulator.log", errors="replace").read():
            log("the host GPU renderer failed; falling back to SwiftShader")
            stop(p)
            return boot_emulator("swiftshader_indirect")
        rc, out = adb("shell", "getprop", "sys.boot_completed", timeout=15)
        if rc == 0 and out.strip().endswith("1"):
            break
        time.sleep(1 if warm else 3)
    if not warm:
        for k in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            adb("shell", "settings", "put", "global", k, "0")
        adb("shell", "settings", "put", "secure", "show_ime_with_hard_keyboard", "0")
        adb("shell", "svc power stayon true; settings put system screen_off_timeout 2147483647", timeout=30)
        settle()
        rc, out = adb("emu", "avd", "snapshot", "save", SNAPSHOT, timeout=180)
        if rc == 0 and "OK" in out:
            open(key_file, "w").write(key)
            log("saved the clean snapshot")
        else:
            log("warning: saving the snapshot failed: " + out.strip()[-200:])
    adb("shell", "input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard", timeout=30)
    adb("logcat", "-c")
    log(f"emulator ready after {time.time() - T0:.0f}s")
    return p


def settle():
    """After a cold boot, wait until the system processes hold still before snapshotting."""
    last = None
    for _ in range(40):
        time.sleep(5)
        rc, out = adb("shell", "getprop sys.boot_completed; pidof surfaceflinger system_server", timeout=20)
        cur = out.split()
        if rc == 0 and len(cur) == 3 and cur[0] == "1" and cur == last:
            return
        last = cur
    raise Infra("emulator unstable after boot")


# ------------------------------------------------------------------ results
def parse_instrument(text):
    """Counts and failures from `am instrument -r` output."""
    tot = dict(tests=0, failures=0, errors=0, skipped=0)
    failed, cur, key, crashed = [], {}, None, None
    for line in text.splitlines():
        m = re.match(r"INSTRUMENTATION_STATUS: (\w+)=(.*)", line)
        if m:
            key = m.group(1)
            cur[key] = m.group(2)
            continue
        m = re.match(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
        if m:
            code, key = int(m.group(1)), None
            if code != 1:
                tot["tests"] += 1
                if code in (-1, -2):
                    tot["failures" if code == -2 else "errors"] += 1
                    failed.append({"test": f"{cur.get('class')}#{cur.get('test')}", "message": cur.get("stack", "")[:800]})
                elif code in (-3, -4):
                    tot["skipped"] += 1
            cur = {}
            continue
        m = re.match(r"INSTRUMENTATION_RESULT: shortMsg=(.*)", line)
        if m:
            crashed = m.group(1)
        if key and not line.startswith("INSTRUMENTATION_"):
            cur[key] = cur.get(key, "") + "\n" + line
    return tot, failed, crashed


# ------------------------------------------------------------------ main
def main():
    global REPORT_DIR
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--ref", help="build this commit in a clean worktree instead of the working tree")
    ap.add_argument("--class", dest="cls", help="FQCN[#method], comma-separated")
    a = ap.parse_args()

    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    label = re.sub(r"[^A-Za-z0-9._-]+", "_", a.ref or "working-tree")[:40]
    REPORT_DIR = f"{STATE}/reports/{stamp}-{label}"
    os.makedirs(REPORT_DIR)
    work = f"{STATE}/work/{stamp}"
    summary = {"result": "infra-error", "reason": None, "ref": a.ref, "sha": None, "class_filter": a.cls,
               "started": datetime.datetime.now().isoformat(timespec="seconds"), "tests": None, "failed": []}
    code, emulator = 2, None
    try:
        for d in glob.glob(f"{STATE}/reports/*"):
            if os.path.getmtime(d) < time.time() - REPORT_RETENTION_DAYS * 86400:
                shutil.rmtree(d, ignore_errors=True)
        lock = wait_for_slot()
        bench = start_bench()
        app_apk, test_apk, summary["sha"] = build(a.ref, work)
        if not app_apk:
            raise BuildFailed()
        emulator = boot_emulator()
        for apk in (app_apk, test_apk):
            rc, out = adb("install", "-r", "-t", apk, timeout=300)
            if rc or "Success" not in out:
                raise Infra("install failed: " + out.strip()[-200:])
        cmd = ["shell", "am", "instrument", "-w", "-r", "-e", "benchUrl", f"http://10.0.2.2:{CONTROL_PORT}"]
        if a.cls:
            cmd += ["-e", "class", a.cls]
        log("running the scenarios")
        rc, out = adb(*cmd, TEST_RUNNER, timeout=3600)
        open(f"{REPORT_DIR}/instrument.txt", "w").write(out)
        tot, failed, crashed = parse_instrument(out)
        summary["tests"], summary["failed"] = tot, failed
        if crashed:
            failed.append({"test": "(instrumentation)", "message": crashed})
            summary["reason"] = "instrumentation crashed"
        if tot["tests"] == 0 and not crashed:
            summary["reason"] = "no scenario ran"
        if rc or crashed or tot["failures"] or tot["errors"] or tot["tests"] == 0:
            summary["result"], code = "fail", 1
            subprocess.run(f"adb -s {SERIAL} exec-out screencap -p > '{REPORT_DIR}/final-screen.png'",
                           shell=True, env=ENV, timeout=30)
        else:
            summary["result"], code = "pass", 0
    except BuildFailed:
        summary["reason"] = "build failed (see gradle.log)"
        summary["failed"] = [{"test": "(build)", "message": "\n".join(
            re.findall(r"^e: .*$", open(f"{REPORT_DIR}/gradle.log", errors="replace").read(), re.M)[:8])}]
        summary["result"], code = "fail", 1
    except Busy as e:
        summary["reason"], code = str(e), 3
    except Infra as e:
        summary["reason"], code = str(e), 2
    except KeyboardInterrupt:
        summary["reason"], code = "interrupted", 2
    finally:
        signal.signal(signal.SIGTERM, signal.SIG_IGN)
        if emulator is not None:
            _, logcat = adb("logcat", "-d", "-v", "threadtime", timeout=60)
            open(f"{REPORT_DIR}/logcat.txt", "w").write(logcat)
            adb("emu", "kill", timeout=15)
            try:
                emulator.wait(timeout=30)
            except subprocess.TimeoutExpired:
                pass
        for p in list(PROCS):
            stop(p)
        if os.path.isdir(f"{work}/src"):
            capture(["git", "-C", REPO, "worktree", "remove", "--force", f"{work}/src"], timeout=120)
        shutil.rmtree(work, ignore_errors=True)
        summary["duration_s"] = round(time.time() - T0)
        summary["exit_code"] = code
        json.dump(summary, open(f"{REPORT_DIR}/summary.json", "w"), indent=2)
        log(f"{summary['result']} ({summary['reason'] or 'ok'}) tests={summary['tests']} in {summary['duration_s']}s")
        for f in summary["failed"][:10]:
            log(f"  FAILED {f['test']}: {f['message'][:200]!r}")
    print(f"RESULT={summary['result']} REPORT_DIR={REPORT_DIR}", flush=True)
    sys.exit(code)


def _term(sig, frame):
    raise KeyboardInterrupt


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, _term)
    signal.signal(signal.SIGHUP, _term)
    main()
