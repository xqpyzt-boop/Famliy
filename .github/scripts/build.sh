#!/usr/bin/env bash
# Runs every check and builds both apps. Called by .github/workflows/android-build.yml.
set -euo pipefail
cd "$(dirname "$0")/../.."

echo "::group::Database functions and access rules"
sudo systemctl start postgresql
(cd / && sudo -u postgres createuser --superuser "$(id -un)")
bash backend/tests/run.sh
echo "::endgroup::"

# The e2e builds are only for the emulator test in smoke.sh. The debug builds are the ones to install.
bash e2e/certificates.sh
if ! gradle --no-daemon --stacktrace :shared:test :apps:child:testDebugUnitTest \
    :apps:child:assembleDebug :apps:parent:assembleDebug \
    :apps:child:assembleE2e :apps:parent:assembleE2e 2>&1 | tee build.log; then
    # Shown on the run's summary page, so the cause is visible without opening the log.
    grep -E '^e: |What went wrong|^> |FAILED' build.log | grep -vE '^> (Task|Configure)' \
        | head -10 | sed 's/^/::error::/' || true
    exit 1
fi

# A paused or unreachable project should be noticed, but should not stop a build.
setting() { sed -n "s/^famliy\.$1=//p" gradle.properties; }
if FAMLIY_LIVE_URL="$(setting supabaseUrl)" FAMLIY_LIVE_KEY="$(setting supabaseKey)" \
    gradle --no-daemon :shared:test --tests '*LiveServerTest' --rerun 2>&1 | tee live.log; then
    echo "::notice title=Live server::The Supabase project answers the apps as expected."
else
    echo "::warning title=Live server::$(grep -E 'FAILED|Exception|Error' live.log | head -8 | tr '\n' ' ')"
fi

# Lets the emulator in the next step use hardware acceleration.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' \
    | sudo tee /etc/udev/rules.d/99-kvm4all.rules >/dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm
