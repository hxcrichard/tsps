"""Build a sideloadable ARM64 test APK from the existing TSPS production builds."""
import argparse
import hashlib
import os
from pathlib import Path
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]

PRIVATE_NAMES = {
    "caches", "saves", "map-editor-backups", "map-edits", "world-admin.token",
    "world-admin.restart.json", "npc-drops-custom.json", "reward-overrides.local.json",
}


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def write_tree(archive, folder, destination, excluded=()):
    for path in sorted(folder.rglob("*")):
        relative = path.relative_to(folder)
        if path.is_symlink() or not path.is_file():
            continue
        if any(part in excluded or part in PRIVATE_NAMES or part.startswith(".env") for part in relative.parts):
            continue
        if path.name.endswith((".local.json", ".jks", ".keystore")) or path.name.startswith("main_file_cache."):
            continue
        archive.write(path, (Path(destination) / relative).as_posix())


def build_engine(output):
    server = ROOT / "server"
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=3) as archive:
        archive.write(server / "target.txt", "server/target.txt")
        archive.write(server / "package.json", "server/package.json")
        for component in ("dist", "plugins", "data", "node_modules"):
            write_tree(archive, server / component, "server/" + component,
                       {".bin", ".cache", "node-datachannel", ".yarn-state.yml", "saves"})


def build_client(output, quest_helper=None):
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=3) as archive:
        write_tree(archive, ROOT / "client/build", "build", {"caches"})
        archive.write(ROOT / "client/scripts/serve-build.mjs", "scripts/serve-build.mjs")
        if quest_helper:
            for filename in ("release.json", "quest-helper.mjs"):
                archive.write(quest_helper / filename, "build/bundled-plugins/" + filename)


def build_plugin_updates(output):
    files = (
        "bosses/maggotking/Eggs.MaggotKing.js",
        "bosses/yama/Contracts.Yama.js",
        "items/OpenableItems.plugin.js",
        "minigames/RaidRewardOverrides.js",
        "minigames/barbarianassault/Gambles.BarbarianAssault.js",
        "minigames/colosseum/QuiverExchange.Colosseum.js",
        "minigames/cox/Rewards.ChambersOfXeric.js",
        "minigames/inferno/CapeExchange.Inferno.js",
        "minigames/toa/Loot.TombsOfAmascut.js",
        "minigames/toa/Rewards.TombsOfAmascut.js",
        "minigames/tob/Rewards.TheatreOfBlood.js",
        "minigames/tzhaar/FireCapeExchange.TzhaarFightCaves.js",
        "npcs/BossRewards.NpcDrops.js",
        "npcs/Editor.NpcDrops.js",
        "npcs/NpcDrops.plugin.js",
        "npcs/OrderedRewards.NpcDrops.js",
        "npcs/Pets.plugin.js",
        "npcs/pets/Sources.Pets.js",
        "quests/questhelper/Launcher.QuestHelper.js",
        "treasuretrails/RewardCaskets.plugin.js",
        "treasuretrails/Rolls.RewardCaskets.js",
        "treasuretrails/beginner/Rewards.BeginnerTreasureTrails.js",
        "treasuretrails/trails/Caskets.TreasureTrails.js",
        "tools/WorldAdmin.plugin.js",
        "tools/worldadmin/Http.WorldAdmin.js",
        "tools/worldadmin/NpcDrops.WorldAdmin.js",
        "tools/worldadmin/Rewards.WorldAdmin.js",
        "tools/worldadmin/panel/NpcDrops.WorldAdmin.js",
        "tools/worldadmin/panel/npc-drops.html",
        "tools/worldadmin/panel/Rewards.WorldAdmin.js",
        "tools/worldadmin/panel/rewards.html",
        "tools/worldadmin/panel/page.html",
        "world/RewardOverrides.js",
    )
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
        for filename in files:
            archive.write(ROOT / "server/plugins" / filename, filename)


def add_runtime(apk, runtime):
    names = {}
    digests = {}
    folder = "lib/arm64-v8a/"
    apk.write(runtime / "node", folder + "libtsps_node.so")
    for library in sorted(runtime.glob("*.so*")):
        digest = hashlib.sha256(library.read_bytes()).hexdigest()
        if digest not in digests:
            packaged = f"libtsps_dep_{len(digests)}.so"
            digests[digest] = packaged
            apk.write(library, folder + packaged)
        names[library.name] = digests[digest]
    apk.writestr("assets/runtime-libraries.txt", "\n".join(f"{name} {library}" for name, library in names.items()))


def add_quest_helper(apk, java_runtime, ndk, output):
    jre = java_runtime / "lib/jvm/java-21-openjdk"
    bridge = ROOT / "tools/quest-helper-bridge/build/install/offline-quest-helper-bridge"
    if not (bridge / "lib").is_dir() or not (jre / "lib/modules").is_file():
        raise ValueError("Build the Quest Helper distribution and prepare the Android ARM64 JDK first")
    toolchain, = (ndk / "toolchains/llvm/prebuilt").glob("*/bin")
    clang = toolchain / ("clang.exe" if os.name == "nt" else "clang")
    launcher = output / "libtsps_quest_helper.so"
    run(clang, "--target=aarch64-linux-android29", "-Wall", "-Wextra", "-Werror",
        HERE / "quest-helper-launcher.c", "-ldl", "-o", launcher)
    apk.write(launcher, "lib/arm64-v8a/" + launcher.name)
    asset = output / "quest-helper.zip"
    with zipfile.ZipFile(asset, "w", zipfile.ZIP_DEFLATED, compresslevel=3) as bundle:
        for directory in ("conf", "legal", "lib"):
            for source in sorted((jre / directory).rglob("*")):
                if source.is_file() and source.name not in {"ct.sym", "jexec", "jspawnhelper"}:
                    bundle.write(source, "java/" + source.relative_to(jre).as_posix())
        system_libs = {"libandroid.so", "libbinder_ndk.so", "libmediandk.so", "libOpenSLES.so"}
        for source in sorted((java_runtime / "lib").glob("*.so*")):
            if source.is_file() and source.name not in system_libs:
                bundle.write(source, "java/dependencies/" + source.name)
        for source in sorted(bridge.rglob("*")):
            if source.is_file() and source.relative_to(bridge).parts[0] != "bin":
                bundle.write(source, "bridge/" + source.relative_to(bridge).as_posix())
    apk.write(asset, "assets/quest-helper.zip", compress_type=zipfile.ZIP_STORED)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--sdk", type=Path, required=True)
    parser.add_argument("--runtime", type=Path, required=True)
    parser.add_argument("--zxing", type=Path, required=True, help="ZXing core 3.5.3 JAR")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--quest-helper-java", type=Path, help="Extracted Android ARM64 OpenJDK 21 package and libraries")
    parser.add_argument("--quest-helper-client", type=Path, help="Signed release.json and quest-helper.mjs from the plugin hub")
    parser.add_argument("--ndk", type=Path, help="Android NDK for the Quest Helper launcher")
    args = parser.parse_args()
    if len({bool(args.quest_helper_java), bool(args.quest_helper_client), bool(args.ndk)}) != 1:
        parser.error("--quest-helper-java, --quest-helper-client and --ndk must be used together")
    output = args.output.resolve()
    output.mkdir(parents=True, exist_ok=True)
    classes = output / "classes"
    classes.mkdir(exist_ok=True)
    tools = args.sdk / "build-tools/35.0.0"
    android = args.sdk / "platforms/android-35/android.jar"
    platform_suffix = ".exe" if os.name == "nt" else ""
    script_suffix = ".bat" if os.name == "nt" else ""

    run("javac", "--release", "11", "-classpath", os.pathsep.join(map(str, (android, args.zxing))),
        "-d", classes, *sorted((HERE / "src").rglob("*.java")))
    run(tools / ("d8" + script_suffix), "--min-api", "29", "--lib", android, "--output", output,
        *sorted(classes.rglob("*.class")), args.zxing)
    engine = output / "engine.zip"
    build_engine(engine)
    client = output / "client.zip"
    build_client(client, args.quest_helper_client)
    plugin_updates = output / "plugin-updates.zip"
    build_plugin_updates(plugin_updates)
    unsigned = output / "unsigned.apk"
    aapt = tools / ("aapt2" + platform_suffix)
    resources = output / "compiled-res.zip"
    run(aapt, "compile", "--dir", HERE / "res", "-o", resources)
    run(aapt, "link", "-I", android, "--manifest", HERE / "AndroidManifest.xml", "-o", unsigned, resources)
    with zipfile.ZipFile(unsigned, "a", zipfile.ZIP_DEFLATED, compresslevel=3) as apk:
        apk.write(output / "classes.dex", "classes.dex")
        apk.write(engine, "assets/engine.zip", compress_type=zipfile.ZIP_STORED)
        apk.write(client, "assets/client.zip", compress_type=zipfile.ZIP_STORED)
        apk.write(plugin_updates, "assets/plugin-updates.zip", compress_type=zipfile.ZIP_STORED)
        apk.write(HERE / "host.cjs", "assets/host.cjs")
        apk.write(HERE / "stopped-settings.cjs", "assets/stopped-settings.cjs")
        with zipfile.ZipFile(args.zxing) as zxing:
            for name in zxing.namelist():
                if name.startswith(("META-INF/LICENSE", "META-INF/NOTICE")):
                    apk.writestr(name, zxing.read(name))
        add_runtime(apk, args.runtime)
        if args.quest_helper_java:
            add_quest_helper(apk, args.quest_helper_java, args.ndk, output)
    aligned = output / "aligned.apk"
    run(tools / ("zipalign" + platform_suffix), "-f", "4", unsigned, aligned)
    key = output / "test-signing.jks"
    if not key.is_file():
        run("keytool", "-genkeypair", "-keystore", key, "-storepass", "android", "-keypass", "android",
            "-alias", "tsps-test", "-keyalg", "RSA", "-keysize", "2048", "-validity", "3650", "-dname", "CN=TSPS Local Test")
    apk = output / "TSPS-Local.apk"
    run(tools / ("apksigner" + script_suffix), "sign", "--ks", key, "--ks-pass", "pass:android", "--out", apk, aligned)
    run(tools / ("apksigner" + script_suffix), "verify", apk)


if __name__ == "__main__":
    main()
