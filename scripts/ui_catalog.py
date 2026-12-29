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
    "AI needs a valid temporary token. Tap Connect AI. Nothing was sent.": "AI ko valid temporary token chahiye. AI jodein dabayein. Kuch nahi bheja gaya.",
    "Ask AI instead": "Iske bajay AI se poochhein",
    "Authenticated catalog response (generation separate)": "Authenticated model list mili (generation alag hai)",
    "Catalog complete for this query": "Is query ki model list poori hai",
    "Catalog completeness unknown": "Model list poori hai ya nahi, pata nahi",
    "Catalog result limited": "Model list limited hai",
    "Choose AI provider": "AI provider chunein",
    "Connect Phonei server": "Phonei server jodein",
    "Connection details": "Connection ki details",
    "Could not confirm local data change. Try again or clear app storage.": "Local data badlav confirm nahi hua. Phir koshish karein ya app storage mita dein.",
    "Generation test completed (text untrusted)": "Generation test poora hua (text bharosemand nahi)",
    "More catalog pages available": "Model list ke aur pages hain",

    "Finish or discard your shared analysis draft first.": "Pehle shared analysis draft poora karein ya hata dein.",
    "Finish the current operation first.": "Pehle abhi ka kaam poora karein.",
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
    # Structural navigation/status and permission text: concise, explicit Roman Hindi.
    "AI & language": "AI aur bhasha",
    "AI & offline": "AI aur offline",
    "AI is not connected yet. Local commands still work. Tap Connect AI. Nothing was sent.": "AI abhi connect nahi hai. Local commands kaam karte hain. AI jodein dabayein. Kuch nahi bheja gaya.",
    "AI session configured": "AI session set hai",
    "AI session no longer configured. Nothing was sent.": "AI session ab set nahi hai. Kuch nahi bheja gaya.",
    "AI token missing": "AI token chahiye",
    "Action approvals": "Action permissions",
    "Allow once": "Ek baar permission",
    "Always allow": "Hamesha permission",
    "Always allow · tap to revoke": "Hamesha permission · hatane ke liye dabayein",
    "Android assistant integration": "Android assistant jodein",
    "Any current operation will stop and your unsent draft will be discarded.": "Abhi ka kaam rukega aur unsent draft hat jayega.",
    "Ask for approval again each time?": "Har baar phir se permission poochhein?",
    "Chat": "Chat",
    "Confirm": "Confirm karein",
    "Connect AI": "AI jodein",
    "Dev AI session configured": "Dev AI session set hai",
    "Device diagnostics": "Phone ki jaanch",
    "Hands-free listening": "Hands-free sunna",
    "Keep current chat": "Yeh chat rakhein",
    "Local commands ready": "Local commands tayyar",
    "Local commands work without an AI connection. A configured session is not a connection test; every AI request requires review.": "Local commands bina AI connection kaam karte hain. Session set hona connection test nahi hai; har AI request pehle check karni hogi.",
    "Offline mode": "Offline mode",
    "Personal wake phrase": "Apna wake word",
    "Phone": "Phone",
    "Phone & tasks": "Phone aur kaam",
    "Previous operation stopped.": "Pichhla kaam rok diya.",
    "Privacy & data": "Privacy aur data",
    "Research": "Khoj",
    "Return to chat": "Chat par lautein",
    "Routines & approvals": "Routines aur permissions",
    "Start a new chat?": "Nayi chat shuru karein?",
    "Start new chat": "Nayi chat shuru karein",
    "Stay": "Yahin rahein",
    "Stop and switch": "Rokkar badlein",
    "Stop routine and start": "Routine rokein, phir shuru karein",
    "Switch screens?": "Screen badlein?",
    "Talk now": "Abhi bolein",
    "Tasks": "Kaam",
    "The current voice, AI, reading or language download will stop. Your draft, chat and active routine stay here.": "Abhi ki voice, AI, reading ya language download rukegi. Aapka draft, chat aur active routine yahin rahega.",
    "Type a command, speak, or choose a task above.": "Command likhein, bolein, ya upar koi kaam chunein.",
    "Use AI in chat": "Chat mein AI use karein",
    "Voice & shortcuts": "Voice aur shortcuts",
    "Web & research": "Web aur khoj",
    "Your active routine will stop. Check any previous action first; no further steps will run. An unsent draft will be discarded.": "Active routine rukegi. Pehle pichhli action ka result check karein; koi agla step nahi chalega. Unsent draft hat jayega.",
    # Endpoint status remains factual: a catalog fetch is not authentication or generation proof.
    "AI token expiry passed": "AI token expire ho gaya",
    "AI token needs review": "AI token check karein",
    "Enabled session is separate from this draft.": "Enabled session is draft se alag hai.",
    "Endpoint hidden": "Endpoint chhupa hai",
    "Generation test failed": "Generation test fail hua",
    "Generation test not recorded": "Generation test record nahi hua",
    "Generation test returned text (untrusted)": "Generation test mein text mila (bharosemand nahi)",
    "Last status check: active snapshot": "Pichhli status check: active tha",
    "Last status check: reauthentication required": "Pichhli status check: dobara login chahiye",
    "Last status check: unavailable": "Pichhli status check: unavailable",
    "Model": "Model",
    "Model chosen by server": "Model server chunta hai",
    "Model discovery not recorded": "Model list check record nahi hui",
    "Model list fetched (not authentication proof)": "Model list mili (login ka proof nahi)",
    "No AI endpoint configured": "AI endpoint set nahi hai",
    "Phonei gateway": "Phonei gateway",
    "Selection changed; verification not recorded.": "Selection badli; verification record nahi hua.",
    "Status check not run": "Status check nahi hui",
    "Type a command or choose a task above.": "Command likhein ya upar koi kaam chunein.",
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
