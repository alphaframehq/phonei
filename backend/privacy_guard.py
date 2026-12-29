"""Conservative, inspection-only cloud text guard. This is not comprehensive DLP.

Keep the Android and gateway synthetic regression fixtures aligned; the
original approved multilingual text is never rewritten for inference.
"""
import re
import unicodedata


PRIVATE_LABEL = re.compile(
    r"\b(?:otp|password|passcode|upi|banking|bank account|credit card|debit card|cvv|aadhaar)\b|"
    r"\bp[ ._-]*i[ ._-]*n\b|"
    r"आधार|पासवर्ड|ओटीपी|पिन|भुगतान|contraseña|mot de passe|passwort|senha|كلمة المرور|kata sandi|パスワード|"
    r"\b(?:api|access|refresh|auth|session)[ ._-]*(?:key|token|secret)\b|"
    r"\bsession[ ._-]*id\b|\b(?:client|signing)[ ._-]*secret\b|"
    r"\bprivate[ ._-]*key\b|\bauthorization *:|"
    r"\bbearer +(?=[a-z0-9._~+/=-]{8,})(?=[a-z0-9._~+/=-]*[0-9._~+/=-])[a-z0-9._~+/=-]+"
)
PRIVATE_NUMBER = re.compile(r"[0-9](?:[ .,/()\-–—]*[0-9]){5}")
PARAGRAPH_BREAKS = "\r\n\x85\u2029"
ALLOWED_ISO_WHITESPACE = "\t\n\r\x85"
MAX_ISOLATE_DEPTH = 16


def unsafe_format(text):
    """Reject unsafe ordering/control structure, not ordinary writing-system joiners."""
    depth = 0
    for char in text:
        code = ord(char)
        if (0x202A <= code <= 0x202E or 0xD800 <= code <= 0xDFFF
                or ((code < 32 or 0x7F <= code <= 0x9F)
                    and char not in ALLOWED_ISO_WHITESPACE)):
            return True
        if 0x2066 <= code <= 0x2068:
            depth += 1
            if depth > MAX_ISOLATE_DEPTH:
                return True
        elif code == 0x2069:
            depth -= 1
            if depth < 0:
                return True
        elif depth and char in PARAGRAPH_BREAKS:
            return True
    return depth != 0


def inspection_text(text):
    """Fold compatibility forms, format obfuscation, spacing and decimal digits."""
    parts = []
    for char in unicodedata.normalize("NFKC", text):
        code = ord(char)
        category = unicodedata.category(char)
        if (category == "Cf" or code == 0x034F or 0x180B <= code <= 0x180F
                or 0xFE00 <= code <= 0xFE0F or 0xE0100 <= code <= 0xE01EF):
            continue
        if char in ALLOWED_ISO_WHITESPACE or category.startswith("Z"):
            parts.append(" ")
        else:
            digit = unicodedata.decimal(char, None)
            parts.append(str(digit) if digit is not None else char)
    folded = re.sub(r" +", " ", "".join(parts)).strip().lower()
    return unicodedata.normalize("NFC", folded)


def sensitive(text):
    if unsafe_format(text):
        return True
    inspection = inspection_text(text)
    return bool(PRIVATE_LABEL.search(inspection) or PRIVATE_NUMBER.search(inspection))
