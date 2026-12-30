# Recorder One

An early Android prototype focused on device capability checks and a transparent call-recording workflow.

## Current status

Version 0.1.0 is a starter project. It displays Android device information and requests the phone-state permission. It does **not** record calls yet.

## Important Android limitation

A regular third-party Android application cannot guarantee access to both sides of a cellular phone call on every device or Android version. Call audio capture is restricted by Android, device firmware, carrier configuration, and app-store policy. Microphone recording is not equivalent to capturing both sides of a call.

The project will not use Accessibility services, hidden capture, root-only tricks, or other methods to bypass Android privacy controls.

## Build

Open this repository in Android Studio or a compatible cloud Android build environment. The initial project uses Kotlin, Jetpack Compose, Android Gradle Plugin 8.9.1, and compile SDK 35.

## Next milestones

1. Build and install the starter app.
2. Verify phone-state permission behavior on real Samsung hardware.
3. Research permitted Samsung/OEM call-recording integration options.
4. Add local recording library and playback for audio files the user is authorized to access.
5. Only advertise two-way call recording on device configurations where it has been verified.

## Privacy

Recordings are sensitive personal data. Any future recording feature must be clearly indicated, require appropriate permissions and consent, and provide deletion/export controls.
