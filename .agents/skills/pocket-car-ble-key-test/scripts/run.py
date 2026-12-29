"""Run the phone's real Bluetooth-key tests and an isolated, deterministic JVM replay."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET

PACKAGE = "com.otrong.carcontrol.phone"
REPLAY = Path(__file__).resolve().with_name("BleKeyReplay.java")
SUITES = """
BleKeyRehearsalTest BleKeyScreenOffUnlockAndDiagnosticsTest ScreenOffRangingReplayTest
CabinPowerPolicyTest CarAudioFlapAndSeparateLockDebounceTest CarProximityEngineTest
ChargingGateTest DepartureGuardTest GalaxyAddressAutoConfirmTest GalaxyKeyAclTest
GalaxyKeyLockDeliveryPolicyTest GalaxyKeyPeerTest GalaxyKeyPowerSavePolicyTest
GalaxyKeyScanHealthPolicyTest GalaxyKeyWakePolicyTest GalaxyProximityPolicyTest
GalaxyUnlockProfilesTest GalaxyWashModeTest GenericBluetoothKeyTest
GenericKeyCarAudioPopupGuardTest GenericKeyProbePolicyTest KeyRuntimeHistoryTest
LateConnectionApproachTest LynkKeyLinkTest LynkKeyRangingTest LynkWidgetAutomaticLockTest
NetworkProximityArbiterTest PocketProximityTest ProximityMonitorRuntimeTest
ProximityServiceLifecycleTest ReconnectVisitTest SeparateButtonsAndOfficialFailureRollbackTest
BluetoothKeyMonitoringPersistenceTest GalaxyKeyBridgeTest GalaxyLynkUnifiedKeyPickerTest
GalaxyUnlockPreScanTest KeyLockRefreshCoordinatorTest KeyReconnectDiscoveryTest PocketMotionTest
VehicleBeaconVerifierTest FeedbackU375GalaxyLockAndProbeTest GalaxyLiveIslandTest
""".split()
GROUPS = [f"{profile} {delay} {absent}" for profile in ("TUNED", "RESILIENT")
          for delay in (0, 16000) for absent in ("false", "true")]
CASES = {f"{group} {offset}" for group in GROUPS for offset in range(0, 2501, 250)}
NEGATIVES = {f"{profile} {delay} {trace}" for profile in ("TUNED", "RESILIENT")
             for delay in (0, 16000) for trace in ("STRONG_ONLY", "MANUAL_THEN_PAUSE", "LOCK_THEN_PAUSE")}
TRIPS = {f"{profile} ROUND_TRIP {lock}" for profile in ("TUNED", "RESILIENT") for lock in ("false", "true")}


def check_tests(android, suites, full, offline):
    wrapper = android / ("gradlew.bat" if os.name == "nt" else "gradlew")
    command = [str(wrapper)] if os.name == "nt" else ["sh", str(wrapper)]
    command += [":app:testDebugUnitTest", "--rerun"]
    if full:
        command.append(":app:lintDebug")
    else:
        for suite in suites:
            command += ["--tests", f"{PACKAGE}.{suite}"]
    if offline:
        command.append("--offline")
    start = time.time()
    subprocess.run(command + ["--console=plain"], cwd=android, check=True)

    # Never count a previous run's XML, a skipped class, or an empty filter as coverage.
    passed = skipped = 0
    covered = set()
    methods = set()
    required = {f"{PACKAGE}.{s}" for s in suites}
    results = android / "app/build/test-results/testDebugUnitTest"
    for path in results.glob("TEST-*.xml"):
        if path.stat().st_mtime < start:
            continue
        suite = ET.parse(path).getroot()
        name = suite.attrib["name"]
        count = int(suite.attrib["tests"])
        skip = int(suite.attrib["skipped"])
        if int(suite.attrib["failures"]) or int(suite.attrib["errors"]):
            raise ValueError(f"{name} failed")
        passed += count - skip
        skipped += skip
        if skip:
            print(f"Skipped: {name} ({skip})")
        if name in required and count and not skip and count == len(suite.findall("testcase")):
            covered.add(name)
            methods.update(name.split(".")[-1] + "." + t.attrib["name"] for t in suite.findall("testcase"))
    missing = required - covered
    print(f"JUnit: {passed} passed, {skipped} skipped. BLE suites: {len(covered)}/{len(required)}")
    if missing:
        raise ValueError("Missing, stale or skipped BLE suites: " + ", ".join(sorted(missing)))
    if full:
        lint = ET.parse(android / "app/build/reports/lint-results-debug.xml")
        levels = [i.attrib["severity"] for i in lint.findall("issue")]
        errors = levels.count("Error") + levels.count("Fatal")
        print(f"Lint: {errors} errors, {levels.count('Warning')} warnings")
        if errors:
            raise ValueError("Lint errors")
    else:
        print("Lint: not run")
    return methods


def replay(android, jar):
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin" if os.getenv("JAVA_HOME") else Path("")
    classes = android / "app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes"
    classpath = os.pathsep.join(map(str, [classes, jar]))
    with tempfile.TemporaryDirectory(prefix="ble-key-") as temp:
        subprocess.run([str(java_bin / "javac"), "-proc:none", "-encoding", "UTF-8", "-cp",
                        classpath, "-d", temp, str(REPLAY)], check=True)
        result = subprocess.run([str(java_bin / "java"), "-cp", temp + os.pathsep + classpath,
                                 PACKAGE + ".BleKeyReplay"], check=True, timeout=60, stdout=subprocess.PIPE, text=True)
    times, controls = {}, set()
    expected_controls = NEGATIVES | TRIPS
    for row in result.stdout.splitlines():
        if row in expected_controls and row not in controls:
            controls.add(row)
        else:
            key, _, value = row.rpartition(" ")
            if key not in CASES or key in times:
                raise ValueError(f"Unexpected replay output: {row}")
            times[key] = int(value)
    if times.keys() != CASES or controls != expected_controls:
        raise ValueError("Incomplete replay output")
    print(f"Negative controls: {len(NEGATIVES)} without proposals. Cabin round trips: {len(TRIPS)} passed")
    return times


def compare(times, before, recording):
    for group in GROUPS:
        delay = int(group.split()[1])
        misses = sorted(delay + int(k.split()[-1]) for k, t in times.items()
                        if k.startswith(group + " ") and t == -1)
        print(f"{group}: {11 - len(misses)}/11, missed weak starts (ms) {misses}")
    if before is None:
        if -1 in times.values():
            print("Existing misses recorded" if recording else "Missing unlock proposals")
            return recording
        return True
    worse = False
    for key, at in times.items():
        old = before[key]
        if old != at:
            regressed = old != -1 and (at == -1 or at > old)
            worse |= regressed
            print(f"{'REGRESSION' if regressed else 'CHANGED'} {key}: {old} -> {at} ms")
    print(f"Remaining misses: {list(times.values()).count(-1)}. Regression: {worse}")
    return not worse


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd(), help="target Git worktree root")
    parser.add_argument("--full", action="store_true", help="run all phone unit tests and lint")
    parser.add_argument("--offline", action="store_true", help="use cached Gradle dependencies")
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--record", type=Path, help="create a baseline JSON before editing")
    group.add_argument("--compare", type=Path, help="fail on new misses or slower proposals")
    args = parser.parse_args()
    root = args.root.resolve()
    android = root / "android"
    if not (root / ".git").exists() or not (android / "app/build.gradle").is_file():
        raise ValueError("Use --root with the phone project's Git worktree root")
    revision = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=root, text=True).strip()
    dirty = bool(subprocess.check_output(["git", "status", "--porcelain", "--", "android"], cwd=root))
    print(f"Target: {root} @ {revision} android_dirty={dirty}", flush=True)
    sources = android / "app/src/test/java" / PACKAGE.replace(".", "/")
    suites = list(SUITES)
    production = android / "app/src/main/java" / PACKAGE.replace(".", "/")
    if (production / "ConnectedRssiSchedule.java").exists():
        suites.append("LockedApproachCadenceTest")
    if any((production / name).exists() for name in ("DepartureWalkDetector.java", "PowerOffDepartureGuard.java")):
        suites.append("BlePowerOffDepartureGuardTest")
    missing = [s for s in suites if not (sources / (s + ".java")).is_file()]
    if missing:
        raise ValueError("Check the target version and suite names. Missing: " + ", ".join(missing))
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    build = (android / "app/build.gradle").read_text(encoding="utf-8")
    platform = re.search(r"(?m)^\s*compileSdk\s+(\d+)", build)
    if not platform:
        raise ValueError("Check compileSdk in app/build.gradle")
    jar = Path(sdk or "") / "platforms" / ("android-" + platform[1]) / "android.jar"
    if not sdk or not jar.is_file():
        raise ValueError("Set ANDROID_HOME to an SDK containing " + str(jar))
    if args.record and args.record.exists():
        raise ValueError("Choose a new baseline file. Existing files are never overwritten.")
    signature = hashlib.sha256(REPLAY.read_text(encoding="utf-8").encode()).hexdigest()
    before = None
    if args.compare:
        data = json.loads(args.compare.read_text(encoding="utf-8"))
        before = data["times_ms"]
        if (data["replay"] != signature or not isinstance(before, dict) or before.keys() != CASES
                or any(type(t) is not int or t < -1 for t in before.values())):
            raise ValueError("Baseline and current replay differ. Rerun both with the same skill.")
        print(f"Baseline: {data['revision']} android_dirty={data['android_dirty']}", flush=True)

    methods = check_tests(android, suites, args.full, args.offline)
    if args.compare:
        lost = set(data["ble_tests"]) - methods
        if lost:
            raise ValueError("Baseline tests not run: " + ", ".join(sorted(lost)))
    times = replay(android, jar)
    ok = compare(times, before, bool(args.record))
    if args.record:
        args.record.parent.mkdir(parents=True, exist_ok=True)
        with args.record.open("x", encoding="utf-8") as stream:
            json.dump(dict(revision=revision, android_dirty=dirty, replay=signature,
                           ble_tests=sorted(methods), times_ms=times),
                      stream, indent=2)
        print(f"Baseline saved: {args.record}")
    return 0 if ok else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, KeyError, subprocess.SubprocessError, ET.ParseError) as exc:
        sys.exit(f"BLE verification failed: {exc}")
