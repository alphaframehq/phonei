"""Synthetic source contract; never initiates Android backup, restore or transfer."""
import pathlib
import unittest
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parents[2]
ANDROID = "{http://schemas.android.com/apk/res/android}"
DOMAINS = {
    "root", "file", "database", "sharedpref", "external",
    "device_root", "device_file", "device_database", "device_sharedpref",
}


def all_excluded(element):
    return (
        element is not None
        and not element.attrib
        and len(element) == len(DOMAINS)
        and {child.get("domain") for child in element} == DOMAINS
        and all(
            child.tag == "exclude"
            and child.get("path") == "."
            and set(child.attrib) == {"domain", "path"}
            and not len(child)
            for child in element
        )
    )


def modern_denies_both(root):
    return (
        root.tag == "data-extraction-rules"
        and not root.attrib
        and sorted(child.tag for child in root) == ["cloud-backup", "device-transfer"]
        and all_excluded(root.find("cloud-backup"))
        and all_excluded(root.find("device-transfer"))
    )


def manifest_policy(manifest):
    app = manifest.find("application")
    return (
        app is not None
        and app.get(ANDROID + "allowBackup") == "false"
        and app.get(ANDROID + "fullBackupContent") == "@xml/phonei_backup_rules"
        and app.get(ANDROID + "dataExtractionRules") == "@xml/phonei_data_extraction_rules"
        and app.get(ANDROID + "backupAgent") is None
    )


class BackupPrivacyPolicyTest(unittest.TestCase):
    def setUp(self):
        self.manifest = ET.parse(ROOT / "AndroidManifest.xml").getroot()
        self.legacy = ET.parse(ROOT / "res/xml/phonei_backup_rules.xml").getroot()
        self.modern = ET.parse(ROOT / "res/xml/phonei_data_extraction_rules.xml").getroot()

    def test_manifest_links_both_rules_and_disables_backup(self):
        self.assertTrue(manifest_policy(self.manifest))
        sdk = self.manifest.find("uses-sdk")
        self.assertEqual(sdk.get(ANDROID + "minSdkVersion"), "26")
        self.assertGreaterEqual(int(sdk.get(ANDROID + "targetSdkVersion")), 31)

    def test_legacy_android_rules_exclude_all_domains(self):
        self.assertEqual(self.legacy.tag, "full-backup-content")
        self.assertTrue(all_excluded(self.legacy))

    def test_modern_cloud_and_device_transfer_each_exclude_all_domains(self):
        self.assertTrue(modern_denies_both(self.modern))

    def test_missing_device_transfer_is_rejected(self):
        self.modern.remove(self.modern.find("device-transfer"))
        self.assertFalse(modern_denies_both(self.modern))

    def test_one_missing_or_narrowed_domain_is_rejected(self):
        section = self.modern.find("device-transfer")
        sharedpref = section.find("exclude[@domain='sharedpref']")
        sharedpref.set("path", "one.xml")
        self.assertFalse(modern_denies_both(self.modern))
        section.remove(sharedpref)
        self.assertFalse(modern_denies_both(self.modern))

    def test_permissive_include_or_extra_attribute_is_rejected(self):
        section = self.modern.find("cloud-backup")
        ET.SubElement(section, "include", domain="sharedpref", path=".")
        self.assertFalse(modern_denies_both(self.modern))
        self.legacy[0].set("requireFlags", "deviceToDeviceTransfer")
        self.assertFalse(all_excluded(self.legacy))

    def test_manifest_regression_missing_reference_or_enabled_backup_is_rejected(self):
        app = self.manifest.find("application")
        app.set(ANDROID + "allowBackup", "true")
        self.assertFalse(manifest_policy(self.manifest))
        app.set(ANDROID + "allowBackup", "false")
        app.attrib.pop(ANDROID + "dataExtractionRules")
        self.assertFalse(manifest_policy(self.manifest))


if __name__ == "__main__":
    unittest.main()
