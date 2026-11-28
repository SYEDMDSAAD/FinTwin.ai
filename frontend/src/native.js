import { Capacitor } from "@capacitor/core";

/* Only does anything inside the phone apps (Android and iPhone). */
export function installNativeHandlers() {
    if (!Capacitor.isNativePlatform()) return;
    // iPhone: the web view runs under the status bar and notch (see index.css .native-ios)
    if (Capacitor.getPlatform() === "ios") document.documentElement.classList.add("native-ios");
    // Android back button: go back a screen, or leave the app from the first one
    import("@capacitor/app").then(({ App }) => {
        App.addListener("backButton", ({ canGoBack }) => {
            if (canGoBack) window.history.back();
            else App.exitApp();
        });
    });
}

export const isNativeApp = () => Capacitor.isNativePlatform();
export const isIos = () => Capacitor.getPlatform() === "ios";

/* Google sign-in in the phone apps: always on Android; on iPhone only once
   the iOS OAuth client exists (VITE_GOOGLE_IOS_CLIENT_ID), else email only. */
export const nativeGoogleAvailable = () =>
    !isIos() || !!import.meta.env.VITE_GOOGLE_IOS_CLIENT_ID;

let socialReady = null;

/* The sign-in plugin is set up once, with every provider this phone offers:
   Google (when configured) and, on iPhone, Apple. */
async function socialLogin() {
    const { SocialLogin } = await import("@capgo/capacitor-social-login");
    if (!socialReady) {
        const providers = {};
        if (nativeGoogleAvailable()) {
            providers.google = {
                webClientId: import.meta.env.VITE_GOOGLE_CLIENT_ID,
                ...(isIos() ? {
                    iOSClientId: import.meta.env.VITE_GOOGLE_IOS_CLIENT_ID,
                    iOSServerClientId: import.meta.env.VITE_GOOGLE_CLIENT_ID,
                } : {}),
                mode: "online",
                skipAuthOnlyAuthorizationAfterSignIn: true,
            };
        }
        // iPhone's own Apple sheet: no web redirect
        if (isIos()) providers.apple = { redirectUrl: "" };
        socialReady = SocialLogin.initialize(providers).catch((e) => { socialReady = null; throw e; });
    }
    await socialReady;
    return SocialLogin;
}

/* Sign in with Apple: iPhone app only (Apple requires it next to Google there). */
export const nativeAppleAvailable = () => isIos();

/* Resolves to { identityToken, fullName } (the name only on the first sign-in,
   when Apple shares it), or null when the person closes the sheet. */
export async function nativeAppleSignIn() {
    const SocialLogin = await socialLogin();
    try {
        const res = await SocialLogin.login({ provider: "apple", options: { scopes: ["name", "email"] } });
        const r = res?.result;
        if (!r?.idToken) return null;
        const fullName = [r.profile?.givenName, r.profile?.familyName].filter(Boolean).join(" ");
        return { identityToken: r.idToken, fullName };
    } catch (e) {
        if (/cancel|1001/i.test(String(e?.message || e))) return null;
        throw e;
    }
}

/* Google sign-in inside the phone apps. Google blocks its web sign-in in
   app WebViews, so the app uses the phone's own Google sign-in. On Android
   the ID token is issued for the web client ID; on iPhone it may carry the
   iOS client ID, which the identity service also accepts
   (GOOGLE_IOS_CLIENT_ID). Resolves to the ID token, or null when the
   person closes the picker. */
export async function nativeGoogleIdToken() {
    const SocialLogin = await socialLogin();
    try {
        const res = await SocialLogin.login({ provider: "google", options: {} });
        return res?.result?.idToken || null;
    } catch (e) {
        if (/cancel/i.test(String(e?.message || e))) return null;
        throw e;
    }
}
