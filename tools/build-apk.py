#!/usr/bin/env python3
"""Build a signed Android release for the latest stable sing-box."""
import argparse
import atexit
import fcntl
import filecmp
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
VARIANTS = (("", "apk/release", "com.zen.nitro"), ("-stealth", "apk-stealth", "com.lumen.pad"))
RELEASES = ROOT.parent / "releases"
PENDING_PUBLICATION = ROOT / "build/apk-publish.json"


def output(*args):
    return subprocess.check_output(args, text=True).strip()


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def sha(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def replace_atomically(path, text):
    temp = path.with_suffix(path.suffix + ".new")
    temp.write_text(text)
    shutil.copymode(path, temp)
    temp.replace(path)


def signer(apk):
    certs = re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]{64})$",
                       output(android_tools() / "apksigner", "verify", "--print-certs", apk), re.M)
    require(len(certs) == 1, f"Нужна одна действующая подпись: {apk.name}")
    pinned = os.environ.get("ZEN_APK_CERT_SHA256", "").lower()
    require(not pinned or certs[0] == pinned, f"Сертификат не соответствует релизному: {apk.name}")
    return certs[0]


def android_tools():
    sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Android/Sdk"))
    return sdk / "build-tools/34.0.0"


def check_apk(apk, package, abi, version, code, certificate):
    require(signer(apk) == certificate, f"Изменился сертификат: {apk.name}")
    badge = output(android_tools() / "aapt", "dump", "badging", apk)
    fields = (f"name='{package}'", f"versionCode='{code}'", f"versionName='{version}'")
    require(all(s in badge.splitlines()[0] for s in fields) and "application-debuggable" not in badge,
            f"Неверный пакет, вариант или версия: {apk.name}")
    with zipfile.ZipFile(apk) as archive:
        actual = {p.split('/')[1] for p in archive.namelist() if p.startswith('lib/') and p.endswith('.so')}
        require(actual == (set(ABIS) if abi == "universal" else {abi}), f"Неверная архитектура: {apk.name}")


def check_store(catalog, manifest):
    entries = json.loads(catalog.read_text())["apps"]
    for app, key in (("zen-nitro", "universal"), ("zen-nitro-stealth", "universal-stealth")):
        matches = [row for row in entries if row["id"] == app]
        require(len(matches) == 1, f"Нужна одна карточка {app}")
        entry = matches[0]
        require(not entry.get("hidden") and not {"versionName", "versionCode"}.intersection(entry) and
                entry["manifest"] == "zen/zen.json" and
                entry.get("apk", manifest["apk"]["universal"]) == manifest["apk"][key],
                f"Проверьте карточку {app} в Storage Store")


def check_channel(folder, catalog, plan, expected):
    manifest = json.loads((folder / "zen.json").read_text())
    require((manifest["versionName"], manifest["versionCode"]) == (plan["version"], plan["code"]),
            "В канале другая версия")
    require(set(manifest["apk"]) == set(expected), "Неверный набор APK в канале")
    for key, digest in expected.items():
        require(sha(folder / manifest["apk"][key]) == digest, f"В канале другой APK: {key}")
    check_store(catalog, manifest)


def exchange(a, b):
    # Linux RENAME_EXCHANGE. Каталоги находятся на одной файловой системе.
    import ctypes
    libc = ctypes.CDLL(None, use_errno=True)
    if libc.renameat2(-100, os.fsencode(a), -100, os.fsencode(b), 2):
        error = ctypes.get_errno()
        raise OSError(error, os.strerror(error))


def inventory(folder):
    return {p.relative_to(folder): sha(p) for p in folder.rglob("*") if p.is_file()}


def publish_bundle(store, source, plan, expected):
    live = store / "server/updates/zen"
    catalog = live.parent / "catalog.json"
    old = (live / "zen.json").read_bytes()
    require(json.loads(old)["versionCode"] < plan["code"], "Канал уже обновился")
    # Запускаем штатный скрипт через ссылку в закрытой рабочей папке.
    # Скрипт определяет каталог сервера относительно своего пути.
    with tempfile.TemporaryDirectory(dir=store, prefix=".zen-release-") as work:
        staging = Path(work)
        staged = staging / "server/updates/zen"
        shutil.copytree(live, staged)
        publisher = staging / "tools/publish-zen.sh"
        publisher.parent.mkdir()
        publisher.symlink_to(store / "tools/publish-zen.sh")
        notes = plan.get("notes") or f"Обновлено встроенное ядро sing-box до {plan['core'].removeprefix('v')}."
        subprocess.run([publisher, notes], env={**os.environ, "ZEN_SRC": str(source)}, check=True)
        check_channel(staged, catalog, plan, expected)
        # Публикатор сохраняет старый манифест и комплект APK. Сверяем
        # резервную копию перед переносом в каталог штатного отката.
        snapshot, = (staging / "backups/zen").iterdir()
        backups = store / "backups/zen"
        backups.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=backups, prefix=".pending-") as tmp:
            saved = shutil.copytree(snapshot, Path(tmp) / snapshot.name)
            for name in ("zen.json", *json.loads(old)["apk"].values()):
                require(sha(saved / name) == sha(live / name), f"Не удалось подтвердить копию {name}")
            saved.rename(backups / snapshot.name)
        require((live / "zen.json").read_bytes() == old, "Канал изменился во время подготовки")
        for sub in ("cores", "geo"):
            require(inventory(live / sub) == inventory(staged / sub), f"Изменились файлы {sub}")
        for filename in ("zen.json", *json.loads(old)["apk"].values()):
            shutil.copymode(live / filename, staged / filename)
        exchange(live, staged)
        try:
            check_channel(live, catalog, plan, expected)
        except BaseException:
            exchange(live, staged)
            raise


def publish_pending():
    if not PENDING_PUBLICATION.exists():
        return
    plan = json.loads(PENDING_PUBLICATION.read_text())
    version, code = plan["version"], plan["code"]
    require(re.fullmatch(r"\d+\.\d+\.\d+", version) and type(code) is int and
            re.fullmatch(r"v\d+\.\d+\.\d+", plan["core"]), "Некорректная версия APK или ядра")
    release = RELEASES / f"v{version}"
    store = Path(os.environ.get("SM", Path.home() / "Рабочий стол/STORAGE&MESSAGER/PROJECT/PROJECT STORAGE/storage-messenger")).resolve()
    live = store / "server/updates/zen"
    catalog = live.parent / "catalog.json"
    manifest = json.loads((live / "zen.json").read_text())
    require(manifest["versionCode"] <= code, "В канале уже более новая сборка")
    check_store(catalog, manifest)
    require(set(manifest["apk"]) == {a + s for s, _, _ in VARIANTS for a in (*ABIS, "universal")},
            "Неполный комплект в действующем канале")
    checksums = {}
    for line in (release / "SHA256.txt").read_text().splitlines():
        digest, name = line.split()
        require(name not in checksums, f"Дубликат в SHA256.txt: {name}")
        checksums[name] = digest
    require(len(checksums) == 8, "В SHA256.txt должно быть восемь APK")
    expected = {}
    with tempfile.TemporaryDirectory() as work:
        source = Path(work)
        for suffix, folder, package in VARIANTS:
            out = source / "app/build/outputs" / folder
            out.mkdir(parents=True)
            for abi in (*ABIS, "universal"):
                key = abi + suffix
                apk = release / f"ZenNitro-{version}{suffix}-{abi}.apk"
                digest = checksums[apk.name]
                require(sha(apk) == digest, f"Неверная контрольная сумма: {apk}")
                check_apk(apk, package, abi, version, code, signer(live / manifest["apk"][key]))
                expected[key] = digest
                (out / f"app-{abi}-release.apk").symlink_to(apk)
        if manifest["versionCode"] < code:
            assets = source / "app/src/main/assets"
            assets.mkdir(parents=True)
            (assets / "geo").symlink_to(live / "geo")
            (source / "app/build.gradle.kts").write_text(f'versionCode = {code}\nversionName = "{version}"\n')
            publish_bundle(store, source, plan, expected)
    check_channel(live, catalog, plan, expected)
    PENDING_PUBLICATION.unlink()
    print(f"Канал Zen и Storage Store: опубликована версия {version} ({code}), проверено 8 APK.", flush=True)


def build(robot=False):
    os.chdir(ROOT)
    os.environ.setdefault("GOTOOLCHAIN", "go1.26.11+auto")
    os.environ.setdefault("JAVA_HOME", "/usr/lib/jvm/java-17-openjdk-amd64")

    native = Path("native/sbox/build.sh")
    gradle = Path("app/build.gradle.kts")
    pin = re.search(r"^VER=(v[\d.]+)$", native.read_text(), re.M)[1]
    settings = gradle.read_text()
    version = re.search(r'versionName = "([\d.]+)"', settings)[1]
    code = int(re.search(r"versionCode = (\d+)", settings)[1])
    refs = output("git", "ls-remote", "--refs", "--tags", "https://github.com/SagerNet/sing-box")
    tags = re.findall(r"refs/tags/v(\d+\.\d+\.\d+)$", refs, re.M)
    require(tags, "Апстрим не вернул стабильных версий sing-box")
    numbers = lambda s: tuple(map(int, s.split(".")))
    target = "v" + max(tags, key=numbers)
    require(numbers(target[1:]) >= numbers(pin[1:]), "Апстрим старее локального ядра")
    RELEASES.mkdir(exist_ok=True)
    checkpoint = Path("build/apk-update.json")
    if checkpoint.exists():
        plan = json.loads(checkpoint.read_text())
        require(re.fullmatch(r"v[0-9]+\.[0-9]+\.[0-9]+", plan["core"]) and
                re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", plan["version"]) and
                type(plan["code"]) is int and plan["code"] >= code and
                numbers(plan["version"]) >= numbers(version) and numbers(plan["core"][1:]) >= numbers(pin[1:]),
                "Версия в очереди устарела или повреждена")
        target, version, code = plan["core"], plan["version"], plan["code"]
    elif target != pin:
        require(not PENDING_PUBLICATION.exists(), "Сначала опубликуйте уже собранный выпуск")
        major, minor, patch = numbers(version)
        version = f"{major}.{minor}.{patch + 1}"
        code += 1
        require(not (RELEASES / f"v{version}").exists(), f"Версия {version} уже занята")
        pending = checkpoint.with_suffix(".tmp")
        pending.write_text(json.dumps(dict(core=target, version=version, code=code)))
        pending.replace(checkpoint)
    dest = RELEASES / f"v{version}"
    if robot and not checkpoint.exists() and target == pin:
        print(f"sing-box {target}: обновлений APK нет")
        return
    if dest.exists():
        subprocess.run(["sha256sum", "--check", "SHA256.txt"], cwd=dest, check=True)
        if checkpoint.exists():
            checkpoint.replace(PENDING_PUBLICATION)
        print(dest)
        return
    require((ROOT / "keystore.properties").is_file(), "Требуется ключ подписи релизов")
    checker = Path("build/sing-box-check")
    cached_aar = Path.home() / "build/zen-sbox" / f"sing-box-{target}" / "libbox.aar"
    bundled_aar = Path("app/libs/libbox.aar")
    current = checker.exists() and output(checker, "version").splitlines()[0].split()[-1] == target[1:]
    if not (current and cached_aar.is_file() and bundled_aar.is_file() and filecmp.cmp(cached_aar, bundled_aar, shallow=False)):
        subprocess.run([native], env={**os.environ, "ZEN_SBOX_VERSION": target}, check=True)
    require(output(checker, "version").splitlines()[0].split()[-1] == target[1:], "Ошибка версии ядра")
    settings = re.sub(r'versionName = "[\d.]+"', f'versionName = "{version}"', settings, count=1)
    settings = re.sub(r'versionCode = \d+', f'versionCode = {code}', settings, count=1)
    replace_atomically(gradle, settings)
    subprocess.run(["tools/check-configs.sh"], check=True)
    subprocess.run(["./gradlew", ":app:testDebugUnitTest"], check=True)
    subprocess.run(["./gradlew", "--no-daemon", ":app:assembleRelease"], check=True)
    subprocess.run(["tools/build-stealth.sh"], check=True)
    previous = sorted(RELEASES.glob("v*/ZenNitro-*-arm64-v8a.apk"), key=lambda p: numbers(p.parent.name[1:]))
    expected = signer(previous[-1]) if previous else None
    with tempfile.TemporaryDirectory(dir=RELEASES, prefix=".apk-") as work:
        stage = Path(work) / dest.name
        stage.mkdir()
        hashes = []
        with zipfile.ZipFile("app/libs/libbox.aar") as aar:
            cores = {abi: hashlib.sha256(aar.read(f"jni/{abi}/libbox.so")).digest() for abi in ABIS}
        for suffix, folder, package in VARIANTS:
            for abi in (*ABIS, "universal"):
                apk = Path("app/build/outputs") / folder / f"app-{abi}-release.apk"
                expected = expected or signer(apk)
                check_apk(apk, package, abi, version, code, expected)
                with zipfile.ZipFile(apk) as archive:
                    for arch in ABIS if abi == "universal" else (abi,):
                        require(hashlib.sha256(archive.read(f"lib/{arch}/libbox.so")).digest() == cores[arch], f"Ядро не совпало: {apk}")
                released = stage / f"ZenNitro-{version}{suffix}-{abi}.apk"
                shutil.copyfile(apk, released)
                hashes.append(f"{sha(released)}  {released.name}\n")
        (stage / "SHA256.txt").write_text("".join(hashes))
        (stage / "NOTES.md").write_text(f"Zen Nitro {version} для Android, сборка {code}.\n\nВстроенное ядро sing-box обновлено до {target[1:]}. Для обновления выберите тот же пакет и архитектуру, что у установленного приложения.\n")
        replace_atomically(native, re.sub(r"^VER=v[\d.]+$", f"VER={target}", native.read_text(), count=1, flags=re.M))
        stage.rename(dest)
    if checkpoint.exists():
        checkpoint.replace(PENDING_PUBLICATION)
    print(f"Готово: {dest}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--desktop", action="store_true", help="Оставить окно терминала открытым")
    parser.add_argument("--robot", action="store_true", help="Обрабатывать только обновления sing-box")
    parser.add_argument("--publish", action="store_true", help="Выложить проверенный релиз обновления")
    args = parser.parse_args()
    if args.desktop and sys.stdin.isatty():
        atexit.register(input, "Enter — закрыть окно ")
    (ROOT / "build").mkdir(exist_ok=True)
    with (ROOT / "build/apk-update.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise SystemExit("Сборщик APK уже работает")
        if args.publish:
            publish_pending()
        build(robot=args.robot)
        if args.publish:
            publish_pending()
