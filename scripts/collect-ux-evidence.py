"""Collect only known QA screenshot names and validated metadata, never raw logs."""
import json
import pathlib
import re
import struct
import subprocess
import sys
import zlib

UX = {"compact-light", "compact-dark-large-font", "expanded-light", "expanded-dark-large-font",
      "compact-short-dark-large-font", "compact-light-large-font", "phone-landscape-dark-large-font"}
LOCALIZED = {"compact-short-hindi-dark-large-font": ("Hindi", "BUILT_IN", "LTR"),
             "compact-short-rtl-dark-large-font": ("ar", "COMPLETE_SYNTHETIC", "RTL"),
             "compact-short-rtl-fallback-dark-large-font": ("ar", "INCOMPLETE_SYNTHETIC", "LTR")}
LOCALIZED_SHOTS = {"localized-home", "localized-research-dialog", "localized-conversation-return"}
KEYBOARD_PROFILES = {"compact-short-dark-large-font", "phone-landscape-dark-large-font"}
VOICE = {"voice-deny", "voice-once"}
CAPABILITY = {"voice-capability"}
ASSISTANT = {"assistant-entry"}
BACKGROUND = {"background-wake"}
BACKGROUND_SHOTS = {"background-consent", "background-start-result", "background-stopped", "background-input-unavailable"}
ASSISTANT_SHOTS = {"assistant-cold", "assistant-onboarding", "assistant-warm", "assistant-approval-dismissed"}
EXPANDED_SHOTS = {"expanded-composer-draft", "expanded-settings-voice"}
CAPABILITY_SHOTS = {"capability-settings", "capability-result", "capability-dismissed"}
CAPABILITY_OUTCOMES = {"CAPABILITY_NO_SERVICE", "CAPABILITY_LEGACY_UNKNOWN", "CAPABILITY_INSTALLED",
                       "CAPABILITY_DOWNLOAD_PENDING", "CAPABILITY_DOWNLOADABLE", "CAPABILITY_ONLINE_ONLY",
                       "CAPABILITY_NOT_REPORTED", "CAPABILITY_UNKNOWN"}
UX_SHOTS = {"home", "home-device-target", "device", "device-tools", "research", "research-dialog", "automation",
            "settings", "settings-privacy", "approval", "ai-setup", "conversation-return", "phone-shortcut-approval"}
VOICE_SHOTS = {"voice-unavailable", "trained-entry", "permission-dialog", "denied", "grant-no-auto-arm",
               "active", "stopped", "background-before", "resumed-no-rearm", "capture-unavailable", "background-retry-unavailable"}
OUTCOMES = {"NOT_REQUESTED", "NO_ON_DEVICE_SERVICE", "DENIAL_VERIFIED",
            "ONE_TIME_VERIFIED_CAPTURE_NOT_OBSERVED", "ONE_TIME_AND_STOP_VERIFIED",
            "ONE_TIME_STOP_BACKGROUND_VERIFIED"} | CAPABILITY_OUTCOMES


def validate_png(path):
    data = path.read_bytes()
    if len(data) > 20 * 1024 * 1024 or not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("invalid screenshot")
    pos, first, image, end = 8, True, False, False
    while pos + 12 <= len(data):
        size, kind = struct.unpack(">I4s", data[pos:pos + 8])
        if size > len(data) - pos - 12:
            raise ValueError("truncated PNG")
        body = data[pos + 8:pos + 8 + size]
        crc, = struct.unpack(">I", data[pos + 8 + size:pos + 12 + size])
        if zlib.crc32(kind + body) != crc:
            raise ValueError("invalid PNG checksum")
        if first:
            if kind != b"IHDR" or size != 13:
                raise ValueError("invalid PNG header")
            width, height = struct.unpack(">II", body[:8])
            if not 0 < width <= 4096 or not 0 < height <= 4096:
                raise ValueError("unexpected screenshot dimensions")
            first = False
        image |= kind == b"IDAT"
        pos += 12 + size
        if kind == b"IEND":
            end = True
            break
    if not image or not end or pos != len(data):
        raise ValueError("incomplete screenshot")


def check_marker(obj, expected):
    if not isinstance(obj, dict) or set(obj) != set(expected) or type(obj.get("sdk")) is not int or any(obj.get(k) is not True for k, v in expected.items() if v is True) or obj != expected:
        raise ValueError("invalid real QA evidence marker")
    return expected


def check_ime(obj, profile, sdk):
    return check_marker(obj, {"profile": profile, "sdk": int(sdk), "type": "INPUT_METHOD", "composerAbove": True,
                "sendAbove": True, "exactDraft": True, "navRestored": True})


def check_locale(obj, profile, sdk):
    language, fixture, direction = LOCALIZED[profile]
    return check_marker(obj, {"profile": profile, "sdk": int(sdk), "language": language, "fixture": fixture,
                "direction": direction, "navMirroringVerified": True, "draftExact": True,
                "researchCancelVerified": True, "tasksReturnVerified": True})


def main(profile, sdk, log, destination, keyboard_expected="false"):
    if keyboard_expected not in {"true", "false"} or (keyboard_expected == "true" and (profile not in KEYBOARD_PROFILES or sdk != "36")):
        raise ValueError("invalid keyboard evidence expectation")
    if profile not in UX | VOICE | CAPABILITY | ASSISTANT | BACKGROUND | set(LOCALIZED) or sdk not in {"30", "36"} or (profile in LOCALIZED and sdk != "36"):
        raise ValueError("unexpected profile / API")
    destination = pathlib.Path(destination) / profile
    destination.mkdir(parents=True, exist_ok=False)
    allowed = (UX_SHOTS | EXPANDED_SHOTS if profile.startswith("expanded-") else UX_SHOTS) if profile in UX else (LOCALIZED_SHOTS if profile in LOCALIZED else CAPABILITY_SHOTS if profile in CAPABILITY else ASSISTANT_SHOTS if profile in ASSISTANT else BACKGROUND_SHOTS if profile in BACKGROUND else VOICE_SHOTS)
    shots, config, targets, passed, capability, assistant, background, reentry = set(), None, [], None, None, None, None, None
    keyboard, localized = None, None
    for line in pathlib.Path(log).read_text(encoding="utf-8", errors="replace").splitlines():
        if line.startswith("PHONEI_QA_SCREEN "):
            name = line.removeprefix("PHONEI_QA_SCREEN ").strip()
            if name not in {profile + "-" + slug + ".png" for slug in allowed}:
                raise ValueError("unexpected screenshot marker")
            shots.add(name)
        if line.startswith("PHONEI_QA_CONFIG "):
            obj = json.loads(line.removeprefix("PHONEI_QA_CONFIG "))
            if obj.get("profile") != profile or obj.get("sdk") != int(sdk):
                raise ValueError("incorrect config provenance")
            if not all(isinstance(obj.get(k), (int, float)) for k in ("widthDp", "heightDp", "fontScale")):
                raise ValueError("invalid config dimensions")
            if not isinstance(obj.get("dark"), bool):
                raise ValueError("invalid dark-mode result")
            config = {k: obj[k] for k in ("profile", "sdk", "widthDp", "heightDp", "fontScale", "dark")}
        if line.startswith("PHONEI_QA_TARGET "):
            obj = json.loads(line.removeprefix("PHONEI_QA_TARGET "))
            if obj.get("profile") != profile or obj.get("label") != "Send ↑":
                raise ValueError("unexpected target metadata")
            if not all(isinstance(obj.get(k), int) and obj[k] > 0 for k in ("widthDp", "heightDp")):
                raise ValueError("invalid target")
            targets.append({k: obj[k] for k in ("profile", "label", "widthDp", "heightDp")})
        if line.startswith("PHONEI_QA_CAPABILITY "):
            obj = json.loads(line.removeprefix("PHONEI_QA_CAPABILITY "))
            if profile not in CAPABILITY or obj.get("profile") != profile or obj.get("sdk") != int(sdk):
                raise ValueError("incorrect capability provenance")
            if obj.get("status") not in CAPABILITY_OUTCOMES or not isinstance(obj.get("pendingObserved"), bool):
                raise ValueError("invalid capability status")
            if obj.get("microphoneOp") not in {"INACTIVE_OBSERVED", "UNAVAILABLE"} or obj.get("uidTraffic") not in {"UNCHANGED", "UNAVAILABLE"}:
                raise ValueError("invalid capability evidence")
            capability = {k: obj[k] for k in ("profile", "sdk", "status", "pendingObserved", "microphoneOp", "uidTraffic")}
        if line.startswith("PHONEI_QA_ASSISTANT "):
            obj = json.loads(line.removeprefix("PHONEI_QA_ASSISTANT "))
            if profile not in ASSISTANT or obj.get("profile") != profile or obj.get("sdk") != int(sdk):
                raise ValueError("incorrect assistant provenance")
            memberships = {"SELECTED", "NOT_SELECTED", "UNAVAILABLE", "UNKNOWN"}
            before, after = obj.get("membershipBefore"), obj.get("membershipAfter")
            if before not in memberships or after not in memberships or (before in {"SELECTED", "NOT_SELECTED"} and after != before):
                raise ValueError("unexpected role membership change")
            if obj.get("settings") not in {"ROLE_UNAVAILABLE", "SETTINGS_UNAVAILABLE", "SYSTEM_SETTINGS_OPENED"} or obj.get("microphoneOp") not in {"INACTIVE", "UNAVAILABLE"}:
                raise ValueError("unexpected assistant evidence")
            assistant = {k: obj[k] for k in ("profile", "sdk", "membershipBefore", "membershipAfter", "settings", "microphoneOp")}
        if line.startswith("PHONEI_QA_BACKGROUND_WAKE "):
            obj = json.loads(line.removeprefix("PHONEI_QA_BACKGROUND_WAKE "))
            if profile not in BACKGROUND or obj.get("profile") != profile or obj.get("sdk") != int(sdk):
                raise ValueError("incorrect background wake provenance")
            outcomes = {"LISTENING": {("FOREGROUND_SERVICE_PRESENT", "NOTIFICATION_STOP")},
                        "RUNTIME_UNAVAILABLE": {("UNAVAILABLE", "INPUT_FAILED"), ("UNAVAILABLE", "INPUT_SILENCED")},
                        "STARTED_INPUT_FAILED": {("FOREGROUND_SERVICE_PRESENT", "INPUT_FAILED"), ("STARTED_BEFORE_BACKGROUND", "INPUT_FAILED")},
                        "STARTED_INPUT_SILENCED": {("FOREGROUND_SERVICE_PRESENT", "INPUT_SILENCED"), ("STARTED_BEFORE_BACKGROUND", "INPUT_SILENCED")}}
            if obj.get("startOutcome") not in outcomes or (obj.get("backgroundService"), obj.get("stop")) not in outcomes[obj["startOutcome"]] or obj.get("physicalWakeAccuracy") != "NOT_TESTED":
                raise ValueError("unexpected background evidence")
            background = {k: obj[k] for k in ("profile", "sdk", "startOutcome", "backgroundService", "stop", "physicalWakeAccuracy")}
        if line.startswith("PHONEI_QA_DRAFT_REENTRY "):
            obj = json.loads(line.removeprefix("PHONEI_QA_DRAFT_REENTRY "))
            if profile != "voice-once" or obj.get("profile") != profile or obj.get("sdk") != int(sdk) or reentry is not None:
                raise ValueError("incorrect draft reentry provenance")
            if not all(isinstance(obj.get(k), bool) for k in ("beforeExact", "launcherObserved", "afterExact", "sameProcess")):
                raise ValueError("invalid draft reentry booleans")
            if not all(isinstance(obj.get(k), str) and re.fullmatch(r"[0-9]+(?: [0-9]+)*", obj[k]) for k in ("beforePid", "afterPid")):
                raise ValueError("invalid own PID evidence")
            if obj["sameProcess"] != (obj["beforePid"] == obj["afterPid"]):
                raise ValueError("inconsistent process evidence")
            reentry = {k: obj[k] for k in ("profile", "sdk", "beforeExact", "launcherObserved", "afterExact", "sameProcess", "beforePid", "afterPid")}
        if line.startswith("PHONEI_QA_IME "):
            if keyboard_expected != "true" or keyboard is not None:
                raise ValueError("unexpected or duplicate IME evidence")
            keyboard = check_ime(json.loads(line.removeprefix("PHONEI_QA_IME ")), profile, sdk)
        if line.startswith("PHONEI_QA_LOCALE "):
            if profile not in LOCALIZED or localized is not None:
                raise ValueError("unexpected or duplicate localized evidence")
            localized = check_locale(json.loads(line.removeprefix("PHONEI_QA_LOCALE ")), profile, sdk)
        if line.startswith("PHONEI_QA_PASS "):
            match = re.fullmatch(r"PHONEI_QA_PASS profile=([a-z-]+) screenshots=(\d+) voice=([A-Z_]+)", line)
            if not match or match[1] != profile or match[3] not in OUTCOMES:
                raise ValueError("invalid QA completion")
            passed = {"screenshots": int(match[2]), "voice": match[3]}
    for name in sorted(shots):
        temporary = destination / (name + ".part")
        try:
            subprocess.run(["adb", "pull", "/data/local/tmp/phonei-qa/" + name, str(temporary)], check=True)
            validate_png(temporary)
            temporary.rename(destination / name)
        finally:
            temporary.unlink(missing_ok=True)
    metadata = {"profile": profile, "sdk": int(sdk), "configuration": config,
                "targets": targets, "screenshots": sorted(shots), "outcome": passed,
                "capability": capability, "assistant": assistant, "backgroundWake": background, "draftReentry": reentry,
                "keyboard": keyboard, "localized": localized}
    (destination / "metadata.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    if passed:
        if len(shots) != passed["screenshots"]:
            raise ValueError("incorrect claimed screenshot count")
        if profile in UX and (config is None or not targets or len(shots) != len(allowed)):
            raise ValueError("incomplete responsive profile")
        if keyboard_expected == "true" and keyboard is None:
            raise ValueError("missing real IME evidence")
        if profile in LOCALIZED and (localized is None or config is None or len(shots) != len(allowed)
                                      or not (320 <= config["widthDp"] < 340 and config["heightDp"] <= 600)
                                      or abs(config["fontScale"] - 2.0) > .05 or config["dark"] is not True):
            raise ValueError("incomplete localized actual profile")
        if profile in CAPABILITY and (len(shots) != len(CAPABILITY_SHOTS) or capability is None or passed["voice"] != capability["status"]):
            raise ValueError("incomplete capability profile")
        if profile in ASSISTANT and (len(shots) != len(ASSISTANT_SHOTS) or assistant is None or passed["voice"] != "NOT_REQUESTED"):
            raise ValueError("incomplete assistant profile")
        if profile in BACKGROUND:
            required = {"background-consent", "background-start-result"}
            if background and background["startOutcome"] == "LISTENING":
                required.add("background-stopped")
            if background and background["startOutcome"] in {"STARTED_INPUT_FAILED", "STARTED_INPUT_SILENCED"}:
                required.add("background-input-unavailable")
            if background is None or passed["voice"] != "NOT_REQUESTED" or shots != {profile + "-" + slug + ".png" for slug in required}:
                raise ValueError("incomplete background wake profile")
        if profile in VOICE and (not shots or passed["voice"] == "NOT_REQUESTED" or passed["voice"] in CAPABILITY_OUTCOMES):
            raise ValueError("missing voice outcome")
        if profile == "voice-deny" and passed["voice"] not in {"NO_ON_DEVICE_SERVICE", "DENIAL_VERIFIED"}:
            raise ValueError("unexpected deny outcome")
        if profile == "voice-once" and passed["voice"] == "DENIAL_VERIFIED":
            raise ValueError("unexpected one-time outcome")
        if profile == "voice-once" and passed["voice"] == "ONE_TIME_STOP_BACKGROUND_VERIFIED":
            required = {profile+"-"+slug+".png" for slug in ("trained-entry","permission-dialog","grant-no-auto-arm","active","stopped","background-before","resumed-no-rearm")}
            if reentry is None or not all(reentry[k] for k in ("beforeExact","launcherObserved","afterExact")) or not required.issubset(shots):
                raise ValueError("background phrase profile lacks exact draft and actual launcher evidence")


if __name__ == "__main__":
    main(*sys.argv[1:])
