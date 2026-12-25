# Famliy backend

One Supabase project: Supabase Auth for the parent's account and PostgreSQL functions for everything else. It replaces the AWS design that was planned here and never deployed. There is no server code to host.

## Set up
1. Create a Supabase project.
2. Run `supabase/migrations/20261225000000_init.sql` once in its SQL editor, or with `supabase db push`.
3. Copy the project URL and the **publishable** key into `gradle.properties` as `famliy.supabaseUrl` and `famliy.supabaseKey`, then rebuild both apps.
4. After creating your own parent account, turn off new sign-ups in the project's Auth settings if nobody else should use this backend.

The publishable key ends up inside the APK and is not a secret. Never put a secret or `service_role` key in the apps or this repository.

## Access rules
- Tables have row level security on, no policies and no grants. Only the functions in the migration can reach them.
- `parent_*` functions need a signed-in parent and only ever see that parent's children.
- `child_*` functions need the device token issued at pairing. The database stores only its SHA-256 hash.
- A pairing code has 40 random bits, works once and expires after 15 minutes. Pairing a new phone disconnects the old one.

## Data minimization
Stored: app name, minutes and notification **count** per day; positions while the child has sharing on; SOS alerts. No function accepts notification text, and unknown fields are dropped. No covert camera or microphone access, hidden app mode, keylogging, or remote file harvesting.

Retention, applied whenever the child's phone syncs: positions 7 days, daily activity 30 days, acknowledged alerts 90 days. Removing a child deletes everything at once, and turning sharing off deletes stored positions.

## Tests
`tests/run.sh` applies the migration to a throwaway database on a plain PostgreSQL 15+ server and checks pairing, isolation between parents, and privileges. CI runs it on every change.
