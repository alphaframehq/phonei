"""Synthetic parity fixtures; never put real credentials or account data here."""
import unittest
from uuid import uuid4

from privacy_guard import sensitive
from server import InputError, validate_request


SENSITIVE_FIXTURES = (
    "pass\u200bword: TEST_ONLY", "ｐａｓｓｗｏｒｄ: TEST_ONLY", "API key: TEST_ONLY",
    "Bearer TEST_ONLY_NOT_A_TOKEN", "session-id: TEST_ONLY", "P.I.N.: TEST_ONLY",
    "123.456", "123\u200b456", "१२३/४५६", "पा\u200dसवर्ड TEST_ONLY",
    "Authorization: TEST_ONLY", "refresh_token: TEST_ONLY", "private key: TEST_ONLY",
    "api\u2060key: TEST_ONLY", "123.45\u200c6", "OTP TEST_ONLY", "ＰＩＮ: TEST_ONLY",
    "pass\u034fword: TEST_ONLY", "pass\ufe0fword: TEST_ONLY", "pass\U000e0100word: TEST_ONLY",
    "123—456", "123,456", "123 (456)", "１２３－４５６", "123\u00a0456",
    "Bearer EXAMPLE123", "access-token: TEST_ONLY", "client secret: TEST_ONLY",
    "mon mot\u00a0de passe est privé", "ｐｉｎ TEST_ONLY",
)
UNSAFE_FORMAT_FIXTURES = (
    "Search for A\u202eBC\u202c", "Search for \u2066abc",
    "Search for abc\u2069", "Bell \x07", "Lone surrogate \ud800",
    "SMS 5550100: A\u202eBC\u202c", "Open https://example.org/a\u202eb\u202c",
    "Read https://example.org/a\u202ab\u202c", "Search for \u2066a\nb\u2069",
    "A \u2067עברית\nmore\u2069", "A \u2067עברית\u2029more\u2069",
    "\u2066" * 17 + "test" + "\u2069" * 17,
)
SAFE_FIXTURES = (
    "مرحبا كيف حالك", "שלום עולם", "क्\u200dषेत्र", "Explain black holes",
    "bearer bonds overview", "A \u2067עברית\u2069 phrase",
    "What time is 12:34:56?", "Café and cafe\u0301", "how to classify café",
    "Ｄｅｓｃｒｉｂｅ ｔｈｅ ｍｏｏｎ", "Symbols ➕ and emoji 👩\u200d💻",
    "ｆｕｌｌｗｉｄｔｈ text", "One\t two\n three",
    "Read about Jupiter and hotpot", "Private keyboard repair",
)


class PrivacyGuardTest(unittest.TestCase):
    def test_sensitive_labels_and_numbers(self):
        for text in SENSITIVE_FIXTURES:
            with self.subTest(text=repr(text)):
                self.assertTrue(sensitive(text))

    def test_reject_unsafe_format_structure(self):
        for text in UNSAFE_FORMAT_FIXTURES:
            with self.subTest(text=repr(text)):
                self.assertTrue(sensitive(text))

    def test_allow_safe_multilingual_and_benign_words(self):
        for text in SAFE_FIXTURES:
            with self.subTest(text=repr(text)):
                self.assertFalse(sensitive(text))

    def test_validator_blocks_and_preserves_original_multilingual_text(self):
        for text in SENSITIVE_FIXTURES + UNSAFE_FORMAT_FIXTURES:
            with self.subTest(text=repr(text)), self.assertRaises(InputError):
                validate_request({"text": text, "language": "Auto", "request_id": str(uuid4())})
        for text in SAFE_FIXTURES:
            with self.subTest(text=repr(text)):
                request_id = str(uuid4())
                value = validate_request({"text": text, "language": "Auto", "request_id": request_id})
                self.assertEqual(value, (text, "Auto", request_id))


if __name__ == "__main__":
    unittest.main()
