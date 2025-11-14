Quincy Edge (Paced)

Quincy is an Android edge-processing application designed to capture images, detections, and telemetry from a corrugated-cardboard unitizer line. It runs on devices like the Samsung S24 and uses on-device inference to provide near-real-time quality control signals.

This document explains how to install Android Studio, configure an S24-like emulator, and run Quincy locally for development.

🚀 Getting Started (Android Studio + S24-like Emulator)
1. Install Requirements

Android Studio (latest): https://developer.android.com/studio

Git: https://git-scm.com/downloads

Android SDK Platform 34+

Android Build Tools 34+

2. Open Quincy in Android Studio

If cloning for the first time:

git clone https://github.com/<YOUR_ORG_OR_USERNAME>/<YOUR_QUINCY_REPO>.git
cd <YOUR_QUINCY_REPO>


Then in Android Studio:

File → Open…

Select the root project folder (the one containing app/)

Allow Gradle to sync and install any required components

3. Install Required SDK Components

Inside Android Studio:
File → Settings → Appearance & Behavior → System Settings → Android SDK

SDK Platforms:

✔ Android 14 (API 34)

SDK Tools:

✔ Android SDK Build-Tools

✔ Android SDK Platform-Tools

✔ Android Emulator

Click Apply → OK

4. Create an Emulator (Samsung S24 Equivalent)

Tools → Device Manager

Create Virtual Device…

Choose Phone → Pixel 8 Pro (strong hardware profile)

Select a system image: API 34 (Android 14)

Name the device: S24-Emu

Finish

5. Build and Run Quincy

In the toolbar, set Run Configuration to app

Select the device S24-Emu

Click Run ▶

Android Studio will:

Build the app

Launch the emulator

Install Quincy

Start the application

🛠 Common Issues

Gradle Sync Fails
Click the elephant icon (Sync Project with Gradle Files) and follow prompts.

Java/JDK Version Problems
Go to:
File → Settings → Build, Execution, Deployment → Build Tools → Gradle
Set Gradle JDK to Embedded JDK (recommended).

Emulator Runs Slowly
Enable hardware acceleration:

macOS: automatic

Windows: enable WSL2 or Windows Hypervisor Platform

🌿 Branch Workflow

main — stable releases

dev — active development

feature/<name> — feature work

bugfix/<name> — fixes

Before opening a pull request:

App builds cleanly on emulator

No large binaries committed (*.apk, *.mp4, *.tflite, etc.)

Logging is reasonable (QLog usage)

Clear PR description and screenshots if UI changes

