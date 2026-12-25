# Famliy

Two Android applications connected through an AWS backend:
- **Child**: transparent child-facing app for location sharing with permission and SOS.
- **Parent**: guardian dashboard for paired-device status, SOS, location, reports, and schedules.

## Current status
This is the first source-code scaffold. The two Android app modules are present. API authentication, AWS deployment, device pairing, background location, usage reporting, schedules, and alert delivery are not implemented yet.

## Build
Open this project in Android Studio with JDK 17 and Android SDK 35, then build the `child` and `parent` app configurations.

## Privacy and safety
The child app remains visible. Location sharing requires Android runtime permission and is disclosed. Notification metadata is limited to app name/time/count. No message content, OTPs, covert sensors, hidden operation, keylogging, or remote file collection.
