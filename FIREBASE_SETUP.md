# Fee Tracker — Firebase Setup & Configuration Guide

## 1. Provisioned Firebase Project & Application Identity

- **Firebase Project ID**: `review-project`
- **Android `applicationId`**: `com.example.review`
- **Google Services Configuration**: `app/google-services.json` (provisioned and verified against the APK signing certificate `7D:0F:84:F7:82:75:35:04:D2:45:40:E8:6B:99:F5:48:10:5B:A7:A0`).

## 2. Firestore Database ID Configuration

- The Firestore database ID is configured in **one centralized place**:
  - Resource file: `app/src/main/res/values/firebase_applet_config.xml` (`R.string.firestore_database_id`)
  - Kotlin resolver: `FirestoreDatabaseConfig.resolveDatabaseId(context)` in `app/src/main/java/com/example/data/FeeTrackerRepository.kt`
- **Current Provisioned Database ID**: `review-db`
- If you intend to switch to `(default)` or another named database in `review-project`, update only the `<string name="firestore_database_id">` value in `app/src/main/res/values/firebase_applet_config.xml` and `firebase.json`.

## 3. Firestore Collections & Paths

- `teachers/{uid}` — Teacher profiles, preferences, and registration approval status.
- `teachers/{uid}/students/{studentId}` — Manually enrolled student directory with effective-month fee and status history.
- `teachers/{uid}/payments/{paymentId}` — Individual fee installments keyed by retry-safe `requestId`.
- `approved_emails/{normalizedEmail}` — Lowercase, trimmed email approval records managed by the two verified administrators.

## 4. Verified Administrator Identities

Both in the Android app (`AdminConfig.ADMIN_EMAILS`) and in `firestore.rules` (`isAdmin()`), administrator access is enforced strictly by the authenticated Firebase user's **verified email** (`request.auth.token.email_verified == true`):
- `admin-one@example.invalid`
- `admin-two@example.invalid`

## 5. Remaining Owner Action in Firebase Console (If Needed)

- **Google Sign-In & Firestore**: Automatically provisioned by AI Studio.
- **Email/Password Authentication Provider**: If not already enabled in `review-project`, open the [Firebase Console](https://console.firebase.google.com/project/review-project/authentication/providers) → **Authentication** → **Sign-in method** → enable **Email/Password**.
- **Permanent User Deletion**: Per security requirements, permanent deletion of another Firebase Authentication user is not exposed in-app and remains an owner operation in the Firebase Console (**Authentication** → **Users**).
