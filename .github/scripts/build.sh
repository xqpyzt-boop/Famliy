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
mirror=()
build() {
    gradle --no-daemon --stacktrace "${mirror[@]}" :shared:test :apps:child:testDebugUnitTest \
        :apps:child:assembleDebug :apps:parent:assembleDebug \
        :apps:child:assembleE2e :apps:parent:assembleE2e 2>&1 | tee build.log
}
attempt=1
until build; do
    # The library servers sometimes refuse a download. Anything else is a real fault.
    if [ "$attempt" -lt 3 ] && grep -q 'Could not \(resolve\|download\|GET\|HEAD\)' build.log; then
        attempt=$((attempt + 1))
        mirror=(--init-script .github/scripts/central-mirror.gradle)
        echo "Downloading a library failed. Attempt $attempt uses a mirror."
        echo "::warning title=Download refused::$(grep -m 1 -E 'Received status code|timed out|Connection reset' build.log || true)"
        sleep 10
        continue
    fi
    # Shown on the run's page, so the cause is visible without opening the log.
    cause="$(grep -E -A 4 '^e: |What went wrong|FAILED$' build.log | head -60 || true)"
    cause="${cause//'%'/%25}"
    echo "::error title=Build::${cause//$'\n'/%0A}"
    exit 1
done

# A paused or unreachable project should be noticed, but should not stop a build.
setting() { sed -n "s/^famliy\.$1=//p" gradle.properties; }
if FAMLIY_LIVE_URL="$(setting supabaseUrl)" FAMLIY_LIVE_KEY="$(setting supabaseKey)" \
    gradle --no-daemon "${mirror[@]}" :shared:test --tests '*LiveServerTest' --rerun 2>&1 | tee live.log; then
    echo "::notice title=Live server::The Supabase project answers the apps as expected."
else
    echo "::warning title=Live server::$(grep -E 'FAILED|Exception|Error' live.log | head -8 | tr '\n' ' ')"
fi

# Lets the emulator in the next step use hardware acceleration.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' \
    | sudo tee /etc/udev/rules.d/99-kvm4all.rules >/dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm
