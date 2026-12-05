# Google Play Data safety and App content source

Single authoritative reference for `com.sza.knc` (shared across Android phone, tablet, TV and Wear OS per `GOOGLE-PLAY` 0.8 rule 1).

Machine-readable inputs: `publishing/play/data-safety.json`, `publishing/play/iarc-answers.json`, and `publishing/privacy/posture-inventory.json`.

## Data safety summary

- **Privacy policy URL:** `https://knc.sza.od.ua/privacy/` (hosted from `docs/privacy.html`; must answer HTTP 200 before Play Console submission).
- **Data collected:** No.
- **Data shared with third parties:** No.
- **Account creation / deletion:** Not applicable (no accounts).
- **Advertising ID:** Not used (`noTelemetry=true`, `ads=false`).
- **Device backup:** Disabled (`android:allowBackup="false"` on both `android/` and `wear/` manifests).
- **Manual diagnostic export:** User-initiated only, redacted before pre-send preview, handed off locally via `FileProvider` share/mail intent or saved locally; zero background network connections.

## App content & IARC checklist

- Complete a **fresh IARC questionnaire** inside Play Console (`copiedRatingId=null`, `freshQuestionnaireRequired=true`) answering all content-exposure questions truthfully for abstract turn-based puzzle gameplay with curated built-in content.
- Declare `targetSdk` meeting current Play floors (`GOOGLE-PLAY` rule 8) at release time, and capture real Wear OS screenshots on both 1.2-inch (192 dp) and 1.39-inch (227 dp) round emulators before opting in to the Wear OS form factor (`GOOGLE-PLAY` rules 12 and 24).
- **Leaderboard sync clause (AD-10):** Any future port or feature (`KNCGAM-0016`) that adds a permission, network client, service, or leaderboard upload MUST update `publishing/privacy/posture-inventory.json`, [the privacy policy](../privacy.html), `publishing/play/data-safety.json`, and this file in the same release before submission.
