# Famliy backend

AWS backend is not deployed yet. Planned services:
- Amazon Cognito for parent/child account authentication and device pairing.
- API Gateway + Lambda for device status, consent records, location updates, SOS, usage summaries, and parent schedules.
- DynamoDB for device pairing, event metadata, and schedules.
- SNS for parent alerts.

No AWS credentials, access keys, or secrets belong in the Android apps or this repository.

## Data minimization
Store only the information required for the feature. Notification reporting is limited to app name, timestamp, and count; never collect message bodies, OTPs, or private notification text. Browsing reports, if enabled, are limited to domain names and require a visible, disclosed VPN-based feature or managed browser. No covert camera/microphone access, hidden app mode, keylogging, or remote file harvesting.
