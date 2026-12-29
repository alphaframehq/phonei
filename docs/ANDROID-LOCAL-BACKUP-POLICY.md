# Android local-data backup policy

Phonei's private preferences may contain opt-in chat history, learned aliases and approval state, local language preferences, routine recovery markers, and user-trained acoustic feature templates (not raw voice recordings). These records should not automatically leave the phone through the Android backup or Android-to-Android device-transfer mechanisms.

The app declares `allowBackup="false"` and also references two explicit rules files. Android 11 and earlier use `fullBackupContent`; Android 12 and later use distinct `cloud-backup` and `device-transfer` sections under `dataExtractionRules`. Each excludes the whole directory for all nine supported private, app-specific external and device-protected data domains. Explicit device-transfer rules are important because Android documents that the `allowBackup` setting alone may not disable device-to-device transfers on all manufacturers' devices. This also avoids restoring an old local approval or voice feature record through a supported automatic transfer.

The policy does not migrate or erase any already-existing backups, control independent OEM copying mechanisms, or implement a user-initiated export. It does not make a claim about Android 16 QPR2 cross-platform/iOS transfer integration; Phonei has no iOS partner app or configured cross-platform transfer in this scope. The app's existing settings for deleting data remain separate. No real user backup, restore, device transfer, account access or cloud provider call is needed to verify these source rules.

Verification: run `python3 tests/privacy/test_backup_policy.py` to check both XML formats, complete domains, manifest references and synthetic unsafe-regression cases. SDK resource linking and installed-device backup/transfer acceptance are distinct; the source test is not proof of every OEM's behavior. Validate with disposable synthetic app data before a release claim.

Platform references: [Android Auto Backup rules](https://developer.android.com/identity/data/autobackup) and [Android 12 backup behavior changes](https://developer.android.com/about/versions/12/behavior-changes-12).
