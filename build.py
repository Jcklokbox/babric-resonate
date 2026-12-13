#!/usr/bin/env python3
"""Build Resonate against the exact Java Beta b1.7.3 Babric client."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import platform
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parent
SCRATCH = ROOT / ".repro"
DIST = ROOT / "build" / "dist"
TOOLS = ROOT / "tools"
MAIN = ROOT / "src" / "main"
TEST = ROOT / "src" / "test"
PINS = json.loads((TOOLS / "dependencies.json").read_text(encoding="utf-8"))
DATE = (1980, 1, 1, 0, 0, 0)
GAME = "b1.7.3"
BOOT_CLASS = "resonate.build.Bootstrap"
KNOT_CLASS = "net.fabricmc.loader.impl.launch.knot.KnotClient"


def log(message):
    print(message, flush=True)


def digest(path, algorithm="sha256"):
    h = hashlib.new(algorithm)
    with path.open("rb") as stream:
        while True:
            chunk = stream.read(1024 * 1024)
            if not chunk:
                return h.hexdigest()
            h.update(chunk)


def matches(path, pin):
    return path.is_file() and all(
        digest(path, field) == pin[field] for field in ("sha256", "sha1") if field in pin
    )


def fetch(name, pin, offline):
    """Populate only a digest-verified cache; never pass a mismatched jar to Java."""
    target = SCRATCH / "deps" / name
    if matches(target, pin):
        return target
    previous = ROOT / ".cache" / name  # optional pre-existing local dev cache
    if offline and not matches(previous, pin):
        raise RuntimeError(f"No verified local copy of {name}; rerun without --offline.")
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(prefix=".download-", dir=target.parent, delete=False) as tmp:
        temp = Path(tmp.name)
    try:
        if matches(previous, pin):
            shutil.copyfile(previous, temp)
        else:
            log(f"Fetching {name}")
            subprocess.run(
                ["curl", "--fail", "--location", "--silent", "--show-error",
                 "--proto", "=https", "--proto-redir", "=https", "--connect-timeout", "18",
                 "--retry", "1", "--max-time", "75", "--output", str(temp), pin["url"]],
                check=True, timeout=165,
            )
        if not matches(temp, pin):
            raise RuntimeError(f"Hash mismatch for {name}; refusing to use it.")
        temp.replace(target)
    finally:
        temp.unlink(missing_ok=True)
    return target


def fetch_group(group, offline):
    return {name: fetch(name, pin, offline) for name, pin in PINS[group].items()}


def command(program):
    java_home = os.environ.get("JAVA_HOME")
    path = Path(java_home, "bin", program) if java_home else shutil.which(program)
    if not path or not Path(path).is_file():
        raise RuntimeError(f"Java 17 JDK required ({program} not found). Set JAVA_HOME or PATH.")
    return str(Path(path).resolve())


def java_env(**overrides):
    omitted = {"JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH"}
    return {key: value for key, value in os.environ.items() if key not in omitted} | overrides


def check_jdk(java, javac):
    for program, pattern in ((javac, r"^javac 17(?:\D|$)"), (java, r'^(?:openjdk|java) version "17(?:\D|$)')):
        version = subprocess.run([program, "-version"], env=java_env(), check=True,
                                 text=True, capture_output=True, timeout=20)
        found = (version.stdout + version.stderr).strip()
        if not re.search(pattern, found, re.MULTILINE):
            raise RuntimeError(f"Expected Java 17 for reproducible compilation and tests, got {found!r}.")


def classpath(jars):
    return os.pathsep.join(map(str, jars))


def compile_java(javac, out, files, cp):
    out.mkdir(parents=True)
    subprocess.run(
        [javac, "-J-XX:ActiveProcessorCount=2", "--release", "17", "-proc:none",
         "-implicit:none", "-encoding", "UTF-8", "-classpath", classpath(cp), "-d", str(out),
         *map(str, sorted(files))],
        env=java_env(), check=True, timeout=180, cwd=ROOT,
    )


def under(directory, glob="*"):
    return {p.relative_to(directory).as_posix(): p for p in directory.rglob(glob) if p.is_file()}


def jar(path, *groups):
    manifest = "META-INF/MANIFEST.MF"
    app = b"Main-Class: resonate.Headphones\r\n" if path.name.startswith("resonate-") else b""
    entries = {manifest: b"Manifest-Version: 1.0\r\n" + app + b"\r\n"}
    for group in groups:
        for name, data in group.items():
            if name in entries:
                raise RuntimeError(f"Duplicate JAR entry: {name}")
            entries[name] = data
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(prefix=".jar-", dir=path.parent, delete=False) as tmp:
        temp = Path(tmp.name)
    try:
        with zipfile.ZipFile(temp, "w", compression=zipfile.ZIP_STORED) as out:
            for name in (manifest, *sorted(n for n in entries if n != manifest)):
                info = zipfile.ZipInfo(name, DATE)
                info.create_system = 3
                info.external_attr = (stat.S_IFREG | 0o644) << 16
                item = entries[name]
                out.writestr(info, item.read_bytes() if isinstance(item, Path) else item)
        temp.chmod(0o644)
        temp.replace(path)
    finally:
        temp.unlink(missing_ok=True)


def knot(java, run, jars, marker, natives=None, soak=0, calibrated=True):
    launch = [
        java, "-XX:ActiveProcessorCount=2", "-Xmx750m", "-Djava.awt.headless=true",
        f"-Duser.home={run}", "-Dfabric.gameVersion=" + GAME, "-Dfabric.log.disableAnsi=true",
        "-Dfile.encoding=UTF-8",
    ]
    if soak:
        launch += [f"-Dresonate.soak={soak}"]
    if natives is not None:
        launch += [f"-Djava.library.path={natives}"]
    launch += [
        "-cp", classpath(jars), KNOT_CLASS, "--gameDir", str(run),
        "--username", "ResonateProbe", "--assetsDir", str(run / "resources"),
    ]
    audio_env = {"ALSOFT_DRIVERS": "null"}
    if marker == "KNOT_PROBE_PASS":
        # Isolated from the user's audio configuration. Keep captures only in
        # the disposable test directory, not in any distributed artifact.
        conf = run / "test-alsoft.ini"
        conf.write_text("[general]\nfrequency=48000\nchannels=stereo\nsample-type=int16\n[wave]\nfile=driver.wav\n", encoding="utf-8")
        audio_env = {"ALSOFT_DRIVERS": "wave", "ALSOFT_CONF": str(conf)}
    child = subprocess.run(launch, cwd=run,
                           env=java_env(LP_NUM_THREADS="1", **audio_env),
                           check=False, timeout=210 + soak, stdout=subprocess.PIPE,
                           stderr=subprocess.STDOUT, encoding="utf-8", errors="replace")
    log(child.stdout.rstrip())
    if child.returncode != 0 or marker not in child.stdout.splitlines():
        raise RuntimeError(f"Knot did not reach {marker} (exit {child.returncode}).")


    if marker == "KNOT_PROBE_PASS":
        verify_portal_mix(run / "driver.wav", child.stdout, calibrated)


def verify_portal_mix(wav, stdout, calibrated):
    import array
    data = wav.read_bytes()
    if data[:4] != b"RIFF" or data[8:12] != b"WAVE" or data[22:28] != bytes.fromhex("020080bb0000") or data[34:36] != b"\x10\x00":
        raise RuntimeError("Expected a 48k stereo PCM16 driver capture")
    windows = re.findall(r"PORTAL mode=(\d+) bytes=(\d+)\.\.(\d+)", stdout)
    if [m for m,_,_ in windows] != ["0","1","2"]:
        raise RuntimeError("Missing or repeated portal modes")
    for mode, a, b in windows:
        # Discard the first 250 ms, including any previous drained buffers.
        audio = array.array("h", data[int(a)+48000:int(b)])
        if len(audio) < 48000:
            raise RuntimeError("Insufficient driver audio for a portal test")
        levels = [(sum(x*x for x in audio[c::2]) / (len(audio)//2))**.5 for c in range(2)]
        if min(levels) < 1:
            raise RuntimeError("Portal driver output is silent")
        log(f"OPENAL_PORTAL mode={mode} output RMS L/R={levels[0]:.1f}/{levels[1]:.1f} (PCM16)")
    log("PORTAL_PASS")
    verify_carrier(data,stdout)
    verify_levels(data,stdout,calibrated)


def verify_levels(data,stdout,calibrated):
    import array
    import math
    labels=("front1","front2","front4","front8","front14","right4","left4","back4","up4","down4",
            "gain2_at8","slider25_at4","stone_down2","stone_right4")
    values={}
    dropped=set()
    for mode,n,a,b,drops in re.findall(r"LEVEL mode=(\d+) id=(\d+) bytes=(\d+)\.\.(\d+) drops=(\d+)",stdout):
        audio=array.array("h",data[int(a):int(b)])
        power=sum(x*x for x in audio)
        if power<1e6 or max(map(abs,audio))>=32766:
            raise RuntimeError(f"No useful headroom or missing signal in {mode}/{n}")
        if drops!="0":
            dropped.add(int(n))
            log(f"LEVEL_DRIVER_DROP mode={mode} id={n} drops={drops}")
        values[int(mode),int(n)]=10*math.log10(power)
    if len(values)!=3*len(labels):
        raise RuntimeError("Incomplete level check")
    error=[]
    for i,label in enumerate(labels):
        v,h,w=[values[m,i] for m in range(3)]
        log(f"OPENAL_LEVEL {label:15} HRTF-native {h-v:+.2f} dB, World-native {w-v:+.2f} dB, World-HRTF {w-h:+.2f} dB")
        if i not in dropped:
            error.append(abs(h-v))
            if calibrated and (abs(h-v)>3 or abs(w-h)>1):
                raise RuntimeError(f"Unexpected dry level offset for {label}")
    if not error:
        raise RuntimeError("No complete dry level comparisons; check test host audio scheduling")
    log(f"OPENAL_LEVEL mean absolute HRTF-native error, {len(error)} intact clips: {sum(error)/len(error):.2f} dB")
    for mode in range(3):
        log(f"OPENAL_SLIDER mode={mode} 25% vs 100%: {values[mode,11]-values[mode,2]:+.2f} dB")


def verify_carrier(data,stdout):
    """Report sideband energy after OpenAL, including scheduling artifacts.
    Absolute pass/fail for the pitch regression is deterministic in WorldMotionTest.
    A delayed guest VM may also produce dropouts here, so record those separately.
    """
    import array
    import math
    windows=re.findall(r"CARRIER mode=(\d+) bytes=(\d+)\.\.(\d+) active=(\d+) solves=(\d+) underruns=(\d+)",stdout)
    if [m for m,*_ in windows]!=["1","2"]:
        raise RuntimeError("Carrier test did not cover both modes")
    n=2*48000
    hann=[.5-.5*math.cos(2*math.pi*i/n) for i in range(n)]
    for mode,a,b,voices,solves,drops in windows:
        # The OpenAL Soft wave backend reports byte counts in file-system
        # blocks. The stereo power sum is insensitive to L/R interleaving.
        start=int(a)+4*21600
        audio=array.array("h",data[start:min(start+4*n,int(b))])
        if len(audio)!=2*n or voices!="1" or int(solves)<2:
            raise RuntimeError("Not enough single-voice driver samples")
        energy=band=0.
        for ear in range(2):
            x=[a*h for a,h in zip(audio[ear::2],hann)]
            energy+=sum(v*v for v in x)
            # Goertzel recurrence at 0.5 Hz spacing, both endpoints included.
            for k in range(2*(1800-13),2*(1800+13)+1):
                c=2*math.cos(2*math.pi*k/n)
                z1=z2=0.
                for v in x:
                    z1,z2=v+c*z1-z2,z1
                band+=z1*z1+z2*z2-c*z1*z2
        if energy<1e6 or band/energy/n<.01:
            raise RuntimeError("Missing or inaudible 1800 Hz carrier")
        ratio=max(1e-12,1-2*band/(n*energy))
        log(f"OPENAL_CARRIER mode={mode} one event, {solves} solves, {drops} underruns: {10*math.log10(ratio):.2f} dB outside 1800 +/- 13 Hz")
    log("CARRIER_PASS")


def remap(java, javac, client, core, work):
    # The cache key changes with the client, the remapper/namespace inputs, or the bootstrap.
    key = hashlib.sha256((TOOLS / "Bootstrap.java").read_bytes())
    for name in sorted(core):
        key.update(PINS["core"][name]["sha256"].encode("ascii"))
    key.update(digest(client).encode("ascii"))
    saved = SCRATCH / "remapped" / (key.hexdigest() + ".jar")
    checksum = saved.with_suffix(".sha256")
    if checksum.is_file() and saved.is_file() and digest(saved) == checksum.read_text().strip():
        return saved
    log("Remapping the official Beta client with Babric Knot (headless)")
    boot = work / "boot-classes"
    compile_java(javac, boot, [TOOLS / "Bootstrap.java"], [core["bload.jar"]])
    run = work / "bootstrap"
    mods = run / "mods"
    mods.mkdir(parents=True)
    mod = dict(schemaVersion=1, id="resonate_build_bootstrap", version="1.0",
               environment="client", entrypoints={"preLaunch": [BOOT_CLASS]})
    jar(mods / "bootstrap.jar", under(boot), {"fabric.mod.json": json.dumps(mod).encode("utf-8")})
    knot(java, run, [*core.values(), client], "RESONATE_REMAP_READY")
    produced = list((run / ".fabric" / "remappedJars").glob("*/client-intermediary.jar"))
    if len(produced) != 1:
        raise RuntimeError("Expected exactly one Knot-generated client-intermediary.jar.")
    with zipfile.ZipFile(produced[0]) as check:
        if "net/minecraft/class_18.class" not in check.namelist():
            raise RuntimeError("Knot output is not in the expected intermediary namespace.")
    saved.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(prefix=".remapped-", dir=saved.parent, delete=False) as tmp:
        temp = Path(tmp.name)
    try:
        shutil.copyfile(produced[0], temp)
        temp.replace(saved)
    finally:
        temp.unlink(missing_ok=True)
    checksum.write_text(digest(saved) + "\n", encoding="ascii")
    return saved


def stage_natives(directory, archives):
    directory.mkdir()
    for archive in archives:
        with zipfile.ZipFile(archive) as source:
            for name in source.namelist():
                # No general unzip; only the pinned Linux shared objects by basename.
                basename = Path(name).name
                if not re.fullmatch(r"lib(?:lwjgl|openal|jinput-linux)(?:64)?\.so", basename):
                    continue
                (directory / basename).write_bytes(source.read(name))
    for name in ("liblwjgl64.so", "libopenal64.so", "libjinput-linux64.so"):
        if not (directory / name).is_file():
            raise RuntimeError(f"Pinned archives are missing {name}.")


def integration(java, run, client, core, assets, station, product, probe, natives, soak=0, calibrated=True):
    mods = run / "mods"
    mods.mkdir(parents=True)
    for artifact in [product, probe, *([station["sta.jar"]] if station else [])]:
        shutil.copyfile(artifact, mods / artifact.name)
    for name, folder in (("stone1.ogg", "step"), ("water.ogg", "liquid"), ("portal.ogg", "portal")):
        destination = run / "resources" / "sound" / folder / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(assets[name], destination)
    knot(java, run, [*core.values(), client, *(station[n] for n in station if n.startswith("s-"))],
         "KNOT_PROBE_PASS", natives, soak, calibrated)


def test(java, javac, work, cp, main, product, client, core, opts):
    test_classes = work / "test-classes"
    compile_java(javac, test_classes, (TEST / "java").rglob("*.java"), [main, *cp])
    for name in ("resonate.geo.GeometryTest", "resonate.geo.BetaShapeTest", "resonate.geo.FieldTest",
                 "resonate.scene.SnapshotTest", "resonate.audio.AudioTest", "resonate.audio.MotionTest",
                 "resonate.audio.WorldMotionTest", "resonate.audio.FieldAudioTest", "resonate.audio.LevelTest"):
        relative = name.replace(".", "/") + ".class"
        if name.endswith(".AudioTest") and not (test_classes / relative).is_file():
            log("No AudioTest in this source tree; skipping it.")
            continue
        subprocess.run(
            [java, "-XX:ActiveProcessorCount=2", "-cp", classpath([test_classes, product, *cp]), name],
            cwd=work, env=java_env(), check=True, timeout=180,
        )
        if name.endswith(".AudioTest"):
            demo = work / "Resonate-Binaural.wav"
            if not demo.is_file():
                raise RuntimeError("AudioTest passed but did not produce the listening demo.")
            shutil.copyfile(demo, DIST / demo.name)
            log(f"build/dist/{demo.name} (synthetic listening demo)")
    for mode in ("--check", "--compare"):
        subprocess.run([java, "-XX:ActiveProcessorCount=2", "-jar", str(product), mode],
                       cwd=work, env=java_env(), check=True, timeout=60)
    shutil.copyfile(work / "Resonate-AB.wav", DIST / "Resonate-AB.wav")
    probe = DIST / "probe.jar"
    probe_classes = {n: p for n,p in under(test_classes, "*.class").items() if n.startswith("resonate/probe/")}
    if not probe_classes or not (TEST / "resources" / "fabric.mod.json").is_file():
        raise RuntimeError("Knot integration probe sources/resources are missing.")
    jar(probe, probe_classes, under(TEST / "resources"))
    assets = fetch_group("linux_test", opts.offline)
    natives = work / "natives"
    stage_natives(natives, [assets["lwjgl-native.jar"], assets["jinput-platform-2.0.5-natives-linux.jar"]])
    log("Running the clean Babric integration probe")
    integration(java, work / "babric", client, core, assets, {}, product, probe, natives, opts.soak)
    if opts.station:
        station = fetch_group("station_test", opts.offline)
        log("Running the StationAPI integration probe")
        integration(java, work / "station", client, core, assets, station, product, probe, natives)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--client", type=Path, help="Local exact official Java Beta b1.7.3 client JAR")
    parser.add_argument("--test", action="store_true", help="Run unit tests and the clean Babric probe (Linux x86-64)")
    parser.add_argument("--station", action="store_true", help="Also test StationAPI alpha.6.5; implies --test")
    parser.add_argument("--offline", action="store_true", help="Use verified files already in the local build cache")
    parser.add_argument("--soak", type=int, default=0, help="Additional seconds of 16-source Babric test; implies --test")
    opts = parser.parse_args()
    if not 0 <= opts.soak <= 3600:
        parser.error("--soak must be between 0 and 3600 seconds")
    opts.test |= opts.station or bool(opts.soak)
    if opts.test and (sys.platform != "linux" or platform.machine() not in ("x86_64", "amd64")):
        parser.error("The shipped test recipe needs Linux x86-64 for pinned LWJGL 2 natives.")
    java, javac = command("java"), command("javac")
    check_jdk(java, javac)
    client = opts.client.resolve() if opts.client else fetch("client.jar", PINS["client"], opts.offline)
    if not matches(client, PINS["client"]):
        raise RuntimeError("--client must point to the unmodified official b1.7.3 client JAR (SHA-1 43db9b498cb67058d2e12d394e6507722e71bb45).")
    core = fetch_group("core", opts.offline)
    version = json.loads((MAIN / "resources" / "fabric.mod.json").read_text(encoding="utf-8"))["version"]
    if not re.fullmatch(r"[a-zA-Z0-9][a-zA-Z0-9.+-]*", version):
        raise RuntimeError("fabric.mod.json must declare a concrete, valid release version.")
    product = DIST / f"resonate-{version}.jar"
    with tempfile.TemporaryDirectory(prefix="work-", dir=SCRATCH) as scratch:
        work = Path(scratch)
        mapped = remap(java, javac, client, core, work)
        compile_cp = [mapped, core["lwjgl.jar"], core["bload.jar"], core["b-sponge-mixin.jar"]]
        compiled = work / "main-classes"
        compile_java(javac, compiled, (MAIN / "java").rglob("*.java"), compile_cp)
        jar(product, under(compiled), under(MAIN / "resources"))
        log(f"{product.relative_to(ROOT)}  SHA-256 {digest(product)}")
        if opts.test:
            test(java, javac, work, compile_cp, compiled, product, client, core, opts)


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile) as exc:
        sys.exit(f"Build failed: {exc}")
