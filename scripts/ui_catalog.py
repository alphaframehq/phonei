"""Generate identical static client/server localization catalog from literal UI pairs."""
import hashlib
import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
source = "\n".join(p.read_text(encoding="utf-8") for p in sorted((ROOT/"src/com/phonei/app").glob("*.java")))
strings = sorted({json.loads(m.group(1)) for m in re.finditer(r'\b(?:tr|safety|translate\.label)\(\s*("(?:[^"\\]|\\.)*")\s*,\s*("(?:[^"\\]|\\.)*")\s*\)', source)})
# Roman Hindi UI phrases use commonly understood technical vocabulary; other labels keep English.
hinglish = {
    "Hey, how can I help?": "Hey, kaise madad karun?", "Your personal AI agent": "Aapka personal AI agent",
    "Ready": "Tayyar", "Control my phone": "Mera phone control karo", "Research anything": "Kuch bhi research karo",
    "Automate my tasks": "Mere kaam automate karo", "Your data": "Aapka data", "Phonei engines": "Phonei engines",
    "Adaptive language": "Adaptive bhasha", "Intelligence router": "AI router", "Device engine": "Device engine",
    "Action engine": "Action engine", "Browser engine": "Browser engine", "Quick controls": "Quick controls",
    "Your offline routines": "Aapki offline routines", "Prepare search": "Search tayyar karo", "Smart Auto": "Smart Auto",
    "Settings": "Settings", "Language & appearance": "Bhasha aur look",
    "App language": "App ki bhasha", "AI reply language": "AI jawab ki bhasha",
    "Voice language": "Voice ki bhasha", "Voice & wake word": "Voice aur wake word",
    "Memory & learning": "Memory aur learning", "Permissions & privacy": "Permissions aur privacy",
    "Advanced & device": "Advanced aur device", "AI & intelligence": "AI aur intelligence",
    "New chat": "Nayi chat", "Past chats": "Purani chats", "Send": "Bhejo",
    "Send ↑": "Bhejo ↑", "Cancel": "Cancel karo", "Continue": "Aage badho",
    "Speak": "Bolo", "Stop": "Roko", "Stopped": "Rok diya", "Thinking…": "Soch raha hai…",
    "Teach a command": "Command sikhao", "Clear saved chats": "Saved chats mitao",
    "All settings": "Saari settings", "Read replies aloud": "Jawab bolkar sunao",
    "Local speech": "Local speech", "App permissions": "App permissions",
    "Keep chat history on this device": "Chat history isi phone par rakho",
    "Delete": "Mitao", "Clear": "Mitao", "Save": "Save karo", "Not sent.": "Nahi bheja.",
    "Cancelled.": "Cancel ho gaya.", "Send to cloud AI?": "Cloud AI ko bhejein?",
    "Open camera": "Camera kholo", "Open calculator": "Calculator kholo",
    "Open system settings": "System settings kholo", "Open Wi-Fi settings": "Wi-Fi settings kholo",
    "Open Bluetooth settings": "Bluetooth settings kholo",
    "Timer: ": "Timer: ", " minutes": " minute", "Set alarm for ": "Alarm lagao ",
    "Local commands": "Local commands", "Type a command or ask anything": "Command likho ya kuch bhi pucho",
    "Download UI language pack?": "UI language pack download karein?",
    "Installed": "Install ho gaya", "English fallback": "English fallback",
    "Check the transcript, then send.": "Text check karke bhejo.",
    "No words recognized.": "Awaaz samajh nahi aayi.",
    "Finish or cancel your active routine first.": "Pehle active routine poori ya cancel karo.",
    "This request contains potentially sensitive information. It was not sent to AI.": "Is request mein sensitive info ho sakti hai. AI ko nahi bheja.",
}
entries = {hashlib.sha256(s.encode()).hexdigest()[:16]: s for s in strings}
version = hashlib.sha256(json.dumps(entries, ensure_ascii=False, sort_keys=True).encode()).hexdigest()[:16]
pairs = list(entries.items())
catalog = {"version": version, "chunks": [dict(pairs[i:i+18]) for i in range(0, len(pairs), 18)],
           "hinglish": {k:v for k,v in hinglish.items() if k in strings}}
out = ROOT/"assets/ui_catalog.json"
data = json.dumps(catalog, ensure_ascii=False, indent=2) + "\n"
if "--check" in sys.argv:
    if not out.exists() or out.read_text(encoding="utf-8") != data:
        raise SystemExit("Regenerate UI catalog with python3 scripts/ui_catalog.py")
else:
    out.write_text(data, encoding="utf-8")
print(f"{len(entries)} fixed labels, {len(catalog['chunks'])} chunks, catalog {version}")
