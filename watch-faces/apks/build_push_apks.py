#!/usr/bin/env python3
"""Build the Watch Face Push APKs in this directory.

For each face module (../<slug>/, :watch-faces-*):
1. Take the built dev APK (run the Gradle assembleDev tasks first).
2. Strip the files Watch Face Push forbids: AGP still emits an
   R-class classes.dex and Gradle/VCS metadata into a hasCode=false
   APK, and Push allows only AndroidManifest.xml, resources.arsc,
   res/** and META-INF/** (signature files after re-signing).
3. Zipalign and re-sign with the debug key (faces are signed with a
   different key from the main app, as Push guidance requires).
4. Run the official validator-push-cli (JDK 21) with
   --package_name=com.vayunmathur.watch and record the token.

Outputs: <name>.apk here + tokens.json (APK file name -> token).
The Watch app bundles this directory as assets and pushes the APKs
with these tokens; tokens bind to exact APK bytes and do not expire,
so any rebuilt APK must be re-validated through this script.

Needs: ANDROID_SDK_ROOT (or ~/Android/Sdk) with a recent build-tools,
JDK21 java (or JAVA21 env), validator jar at
/tmp/wff-investigate/validator-push-cli-1.1.0-alpha01.jar or
VALIDATOR_JAR env.
"""
import json, os, re, subprocess, sys, zipfile

HERE = os.path.dirname(os.path.abspath(__file__))
FACES_DIR = os.path.dirname(HERE)
CLIENT_PACKAGE = "com.vayunmathur.watch"
SDK = os.environ.get("ANDROID_SDK_ROOT", os.path.expanduser("~/Android/Sdk"))
JAVA21 = os.environ.get("JAVA21", os.path.expanduser("~/maos/prebuilts/jdk/jdk21/linux-x86/bin/java"))
VALIDATOR_JAR = os.environ.get(
    "VALIDATOR_JAR", "/tmp/wff-investigate/validator-push-cli-1.1.0-alpha01.jar")
KEYSTORE = os.path.expanduser("~/.android/debug.keystore")

# slug -> (asset name, built apk module dir name). Mirrors generate_wff.py.
FACES = [
    "analog", "pilot", "concentric", "digital_bold", "modular", "analog_arcs",
    "analog_bold", "pilot_bold", "adventure", "field", "expedition", "pacific",
    "chronograph", "vista", "large_scale", "bold_utility", "reveal", "prime",
    "corsa", "rotation", "create", "active", "bedtime", "downtime", "school",
    "track", "time_in_time", "abstract", "arts_culture", "colorform", "shapes",
    "ink", "weave", "curry",
]
STRIP_EXACT = {
    "classes.dex",
    "META-INF/com/android/build/gradle/app-metadata.properties",
    "META-INF/version-control-info.textproto",
}


def run(*args):
    print("+", " ".join(args))
    return subprocess.run(args, check=True, capture_output=True, text=True)


def build_tools():
    bt_root = os.path.join(SDK, "build-tools")
    def _ver_key(name):
        head, sep, tail = name.partition("-")
        nums = tuple(int(x) for x in re.findall(r"\d+", head))
        pre_nums = tuple(int(x) for x in re.findall(r"\d+", tail))
        is_final = 0 if sep else 1
        return (nums, is_final, pre_nums, name)
    candidates = sorted(
        (d for d in os.listdir(bt_root) if os.path.isdir(os.path.join(bt_root, d))),
        key=_ver_key,
        reverse=True,
    )
    if not candidates:
        sys.exit(f"no Android build-tools found under {bt_root}")
    return os.path.join(bt_root, candidates[0])


def main():
    tools = build_tools()
    tokens = {}
    for slug in FACES:
        name = slug.replace("_", "") + ("face" if slug == "abstract" else "")
        module = "watch-faces-" + slug.replace("_", "")
        built = os.path.join(
            FACES_DIR, slug, "build", "outputs", "apk", "dev", f"{module}-dev.apk")
        if not os.path.exists(built):
            sys.exit(f"missing built APK: {built} (run :{module}:assembleDev first)")
        stripped = os.path.join(HERE, f".tmp-{name}-stripped.apk")
        aligned = os.path.join(HERE, f".tmp-{name}-aligned.apk")
        out = os.path.join(HERE, f"{name}.apk")
        try:
            with zipfile.ZipFile(built) as zin, zipfile.ZipFile(stripped, "w", zipfile.ZIP_DEFLATED) as zout:
                for item in zin.infolist():
                    if (item.filename in STRIP_EXACT
                            or item.filename.startswith("META-INF/")
                            or re.fullmatch(r"classes\d*\.dex", item.filename)):
                        continue
                    zout.writestr(item, zin.read(item.filename))
            run(os.path.join(tools, "zipalign"), "-f", "4", stripped, aligned)
            run(os.path.join(tools, "apksigner"), "sign",
                "--ks", KEYSTORE, "--ks-pass", "pass:android",
                "--key-pass", "pass:android", "--out", out, aligned)
            result = subprocess.run(
                [JAVA21, "-jar", VALIDATOR_JAR, "--apk_path", out,
                 "--package_name", CLIENT_PACKAGE],
                capture_output=True, text=True, env={**os.environ, "JAVA_TOOL_OPTIONS": ""},
            )
            print(result.stdout.strip())
            if "Validation is successful" not in result.stdout:
                sys.exit(f"validator failed for {name}: {result.stdout} {result.stderr}")
            match = re.search(r"[Tt]oken[:\s]+(\S+)", result.stdout)
            if not match:
                sys.exit(f"no token in validator output for {name}:\n{result.stdout}")
            tokens[f"{name}.apk"] = match.group(1)
            print(f"ok {name}.apk token recorded")
        finally:
            for tmp in (stripped, aligned):
                if os.path.exists(tmp):
                    os.remove(tmp)
    with open(os.path.join(HERE, "tokens.json"), "w") as f:
        json.dump(tokens, f, indent=2, sort_keys=True)
        f.write("\n")
    print(f"wrote tokens.json with {len(tokens)} tokens")


if __name__ == "__main__":
    main()
