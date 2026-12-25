# Famliy
Two visible Android apps: Child and Parent.

## Child app
- Location permission flow and SOS entry point.
- Notification Listener permission: stores notification app package, timestamp and count only; it does not read message text, notification titles, OTPs or message bodies.
- Usage Access permission: displays today's foreground duration per app through Android UsageStatsManager.
- Both special permissions are explicitly enabled by the device user in Android Settings.

## Backend status
AWS authentication, device pairing, secure synchronization, alerts and schedules are not connected yet.

## Build
Android Studio, JDK 17, Android SDK 35.

## Privacy
The child app remains visible. No hidden operation, covert sensors, keylogging, message-body collection, or remote file harvesting.