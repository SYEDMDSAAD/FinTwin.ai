# iPhone app

The iPhone app is the same web app inside Capacitor, like the Android one. The project lives in `frontend/ios/`.

## Ready in the repo

- Xcode project `frontend/ios/App`:
  - bundle id `ai.fintwin.app`, version 0.2.0 (build 2);
  - Swift Package Manager, so no CocoaPods.
- App icon and splash in the FinTwin purple "F".
- Permission texts:
  - **Camera:** QR scan in Spend Guard.
  - **Microphone:** "Hey FinTwin" and the mic button.
  - **Export compliance:** declared as HTTPS only, so App Store Connect won't ask each upload.
- **Notch and status bar:** the page starts below them (`html.native-ios` in `index.css`), and the bottom bar already respects the home indicator.
- `npm run build:ios` (in `frontend/`): web build pointed at the live API, synced into the Xcode project.
- **CI** (`.github/workflows/ci-ios.yml`) builds the app for the simulator, unsigned, on a macOS runner. It runs on every change to the iOS project and can be started by hand. The built `.app` is kept for 7 days as an artifact.

## What's different from Android

- **No SMS reading.** iOS doesn't let any app read messages, so the feature hides itself on iPhone. iPhone users get transactions from:
  - statement import;
  - forwarded bank alert emails;
  - the iPhone Shortcut (Add data → "Bank SMS on iPhone"), which sends each bank SMS through an Automation.
- **Sign-in on iPhone:** "Continue with Apple" (built), email and password, and "Try the demo". "Continue with Google" appears once its iOS client is set up (see below).

## Only you can do these

1. **A Mac with Xcode,** or use a cloud Mac. The CI job proves the project builds, but signing and uploading need Xcode.
2. **Apple Developer Program** (US$99/year), on the account that will own the app.
3. In Xcode, open `frontend/ios/App/App.xcodeproj`, then:
   - Signing & Capabilities → choose your Team;
   - keep the bundle id `ai.fintwin.app`, or change it here and in `frontend/capacitor.config.json`.
4. Build: `cd frontend && npm run build:ios`. Then in Xcode, Product → Archive → Distribute → App Store Connect. The build lands in TestFlight.
5. **TestFlight** for the beta users (up to 10,000 testers, no review for internal testers).
6. **App Store review:**
   - **Review notes:** "Tap 'Try the demo' on the first screen; no account needed."
   - **Account deletion:** in the app already (Settings → Account → Delete Account), which Apple requires.
   - **Privacy labels:** the same answers as Play's data-safety table in `docs/play-store-release.md`, minus SMS.
   - **Wording:** "information and maths, not investment advice" stays in the description.

## Sign in with Apple and Google on iPhone

Apple's guideline 4.8: an app that offers Google sign-in must also offer Sign in with Apple. Both are built:
- **App:** the buttons on the login screen (`nativeAppleSignIn` / `nativeGoogleIdToken` in `src/native.js`).
- **Server:** `POST /api/auth/apple` in the identity service, which checks Apple's signature, the bundle id, and that the token is fresh.
- **Accounts:** an Apple sign-in with the same email as an existing account signs into that account, exactly like Google. An unverified sign-up's password is replaced, so nobody can squat an email.

**Apple: only the account setup is left.**
1. Apple Developer → Certificates, Identifiers & Profiles → Identifiers → `ai.fintwin.app` → tick **Sign in with Apple**.
2. In Xcode → Signing & Capabilities, the capability shows up from `App/App.entitlements`.

Nothing to set on the server: it accepts tokens for `ai.fintwin.app` by default. Set `APPLE_AUDIENCES` on `fintwin-auth` only if the bundle id changes.

People who choose "Hide my email" get a relay address (`…@privaterelay.appleid.com`). FinTwin's emails to them still arrive once the sending domain is registered under Apple Developer → Services → Sign in with Apple for Email Communication.

**Google: three values to fill in.**
1. Google Cloud Console → APIs & Services → Credentials → Create OAuth client → **iOS**, bundle id `ai.fintwin.app`.
2. Xcode → App target → Build Settings → `GOOGLE_IOS_URL_SCHEME`: replace `com.googleusercontent.apps.set-me` with the client's **reversed** id (Google shows it as "iOS URL scheme").
3. Build with the client id: `VITE_GOOGLE_IOS_CLIENT_ID=<client id> npm run build:ios`.
4. Set `GOOGLE_IOS_CLIENT_ID=<client id>` on `fintwin-auth`, so the identity service accepts tokens issued to it.

Until step 3, the Google button stays hidden on iPhone and Apple plus email sign-in are shown.

## Before each new upload

- Bump the version and build number in Xcode (General → Identity).
- Run `npm test` and `npm run build:ios`.
- Archive.
