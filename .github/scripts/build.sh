#!/usr/bin/env bash
# Runs every check and builds both apps. Called by .github/workflows/android-build.yml.
set -euo pipefail
cd "$(dirname "$0")/../.."

echo "::group::Database functions and access rules"
sudo systemctl start postgresql
(cd / && sudo -u postgres createuser --superuser "$(id -un)")
bash backend/tests/run.sh
echo "::endgroup::"

if ! gradle --no-daemon --stacktrace :shared:test :apps:child:testDebugUnitTest \
    :apps:child:assembleDebug :apps:parent:assembleDebug 2>&1 | tee build.log; then
    # Shown on the run's summary page, so the cause is visible without opening the log.
    grep -E '^e: |What went wrong|^> |FAILED' build.log | grep -vE '^> (Task|Configure)' \
        | head -10 | sed 's/^/::error::/' || true
    exit 1
fi

# Lets the emulator in the next step use hardware acceleration.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' \
    | sudo tee /etc/udev/rules.d/99-kvm4all.rules >/dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm
