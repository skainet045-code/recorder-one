# Recorder One

An Android prototype for a local call-event journal and discovery of existing call-audio files.

## Current status

The app records incoming, missed, and outgoing call events in a local journal. It also includes a library that searches for existing audio files in the device's `Recordings/Call` folder. The library does not create call recordings.

## Android call-audio limitation

A regular third-party Android application cannot guarantee access to both sides of a cellular phone call on every device or Android version. Call audio capture is restricted by Android, device firmware, carrier configuration, and app-store policy. Microphone recording is not equivalent to capturing both sides of a call.

The project does not use Shizuku, root, Accessibility-based audio workarounds, or firmware/CSC changes.

## Build

The project uses Kotlin, Jetpack Compose, Android Gradle Plugin 8.9.1, and compile SDK 35. GitHub Actions builds a debug APK.

## Privacy

Call events and any future recordings are sensitive personal data. Recording features must be clearly indicated, require appropriate permissions and consent, and provide deletion/export controls.
