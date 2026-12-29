"""Bounded reviewed text attachment contract; no file IO, storage or provider work."""
import hashlib
import hmac
import json
import re
import unicodedata

from privacy_guard import sensitive

ATTACHMENT_PATH = "/v1/ai/respond/attachment"
ATTACHMENT_CAPABILITIES_PATH = "/v1/capabilities/attachments"
MAX_ATTACHMENT_BYTES = 4096
MAX_ATTACHMENT_PROVIDER_BYTES = 65_536
MEDIA_TYPE = "text/plain"


class AttachmentError(ValueError):
    """Safe client-facing validation error; never includes content or metadata."""


# Conservative signatures only: there is no file parser or renderer.
_BINARY_PREFIXES = (b"%PDF-", b"PK\x03\x04", b"PK\x05\x06", b"PK\x07\x08",
                    b"{\\rtf", b"\x89PNG", b"\xff\xd8\xff", b"GIF8", b"\x1f\x8b")


def _reviewable(content, raw):
    if raw.startswith(_BINARY_PREFIXES):
        return False
    visible = False
    for char in content:
        cp = ord(char)
        if ((cp < 32 and char not in "\t\r\n") or 0x7f <= cp <= 0x9f
                or cp in (0x061c, 0x200e, 0x200f, 0xfeff)
                or 0x202a <= cp <= 0x202e or 0x2066 <= cp <= 0x206f
                or 0xfdd0 <= cp <= 0xfdef or (cp & 0xffff) in (0xfffe, 0xffff)):
            return False
        # Retain joiners/combining marks exactly when there is a visible base;
        # isolated marks and blank Hangul/Braille fillers are not reviewable.
        if (not char.isspace() and unicodedata.category(char) not in ("Cf","Mn","Mc","Me")
                and cp not in (0x115f,0x1160,0x2800,0x3164,0xffa0)):
            visible = True
    return visible


def reject_active_secret(text, content, secret):
    if secret and (secret in text or secret in content):
        raise AttachmentError("Potentially sensitive text or attachment. Remove it before sending.")


def reviewed_attachment(body):
    """Verify exact client-declared review, Unicode scalar text and byte integrity.

    Review is a client assertion, not a cryptographic proof that someone saw a UI.
    The SHA is integrity metadata only; it is not sent to the model or persisted.
    """
    if (not isinstance(body, dict) or
            set(body) != {"text", "language", "request_id", "reviewed", "attachment"}
            or body["reviewed"] is not True):
        raise AttachmentError("Explicit attachment review required")
    item = body["attachment"]
    if (not isinstance(item, dict) or
            set(item) != {"media_type", "utf8_text", "size_bytes", "sha256"}):
        raise AttachmentError("Invalid reviewed attachment")
    if item["media_type"] != MEDIA_TYPE:
        raise AttachmentError("Only reviewed UTF-8 text/plain attachments are supported")
    content, declared, fingerprint = item["utf8_text"], item["size_bytes"], item["sha256"]
    if (not isinstance(content, str) or not content.strip() or content.startswith("\ufeff")
            or type(declared) is not int or not 1 <= declared <= MAX_ATTACHMENT_BYTES
            or not isinstance(fingerprint, str) or not re.fullmatch("[0-9a-f]{64}", fingerprint)):
        raise AttachmentError("Invalid reviewed attachment")
    try:
        raw = content.encode("utf-8")
    except UnicodeError:
        raise AttachmentError("Invalid reviewed attachment") from None
    if (len(raw) != declared or
            not hmac.compare_digest(hashlib.sha256(raw).hexdigest(), fingerprint)):
        raise AttachmentError("Attachment integrity check failed")
    if not _reviewable(content, raw):
        raise AttachmentError("Invalid reviewed plain text")
    if sensitive(content):
        raise AttachmentError("Potentially sensitive attachment. Remove it before sending.")
    return {key:body[key] for key in ("text","language","request_id")}, content


def attachment_provider_input(text, content):
    """Pass exact reviewed text as structured UNTRUSTED data, not a new instruction."""
    if sensitive(text+"\n"+content):
        raise AttachmentError("Potentially sensitive text or attachment. Remove it before sending.")
    return json.dumps({"user_request":text,"attachment_untrusted_text":content},
                      ensure_ascii=False,separators=(",",":"))


def attachment_capabilities(enabled, max_body):
    """Configured feature metadata only, not a health or billing assertion."""
    return {
        "version":1,
        "state":"configured" if enabled else "disabled",
        "media_types":[MEDIA_TYPE] if enabled else [],
        "max_attachment_bytes":MAX_ATTACHMENT_BYTES,
        "max_request_body_bytes":max_body,
        "operation":"respond",
        "mode":"complete",
        "provider_verification":"not_checked",
    }
