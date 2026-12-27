#!/usr/bin/env bash
# OnePlus Nord 4 (CPH2661, OxygenOS 16 / Android 16) on-device smoke verification for Vole v0.3.0
set -euo pipefail

PKG="com.aarush.vole"
NONCE="vole-smoke-$(date +%s)"
FAILURES=0

echo "=== Vole v0.3.0 On-Device Verification (OnePlus Nord 4) ==="
echo "Nonce: ${NONCE}"
echo

if ! command -v adb >/dev/null 2>&1; then
  echo "[ERROR] adb not found on PATH. Install android-tools or run from host machine."
  exit 1
fi

echo "--- Check 1: Connected device ---"
adb get-state >/dev/null || { echo "[FAIL] No ADB device connected."; exit 1; }
MODEL="$(adb shell getprop ro.product.model | tr -d '\r')"
SDK="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
echo "Device: ${MODEL} (API ${SDK})"

echo "--- Check 2: Accessibility Service enabled ---"
ACC_LIST="$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')"
if echo "${ACC_LIST}" | grep -q "${PKG}"; then
  echo "[PASS] Vole Accessibility Service enabled: ${ACC_LIST}"
else
  echo "[FAIL] Vole Accessibility Service NOT enabled. Enable in Settings -> Accessibility -> Vole Phone Control."
  FAILURES=$((FAILURES + 1))
fi

echo "--- Check 3: Doze battery optimization whitelist ---"
if adb shell dumpsys deviceidle whitelist | tr -d '\r' | grep -q "${PKG}"; then
  echo "[PASS] ${PKG} is exempt from Doze battery optimization."
else
  echo "[FAIL] ${PKG} NOT whitelisted. Run: adb shell dumpsys deviceidle whitelist +${PKG}"
  FAILURES=$((FAILURES + 1))
fi

echo "--- Check 4: Phantom process killer limit (OxygenOS / Android 16) ---"
MAX_PHANTOM="$(adb shell "/system/bin/dumpsys activity settings | grep max_phantom_processes" | tr -d '\r' || true)"
echo "Raw setting: ${MAX_PHANTOM:-<unset>}"
if echo "${MAX_PHANTOM}" | grep -q "2147483647"; then
  echo "[PASS] max_phantom_processes is set to 2147483647."
else
  echo "[WARN] Consider disabling phantom process limit for Termux reliability:"
  echo "       adb shell /system/bin/device_config put activity_manager max_phantom_processes 2147483647"
fi

echo "--- Check 5: Foreground Service (KillSwitchService specialUse) ---"
if adb shell dumpsys activity services "${PKG}" | tr -d '\r' | grep -q "KillSwitchService"; then
  echo "[PASS] KillSwitchService active."
else
  echo "[INFO] Launch Vole once so KillSwitchService starts its foreground notification."
fi

echo "--- Check 6: End-to-End WhatsApp 'Message Yourself' Smoke Test ---"
echo "1) Open Vole, select Pilot (or any agent with Intents + Accessibility enabled)."
echo "2) Ask: \"Message yourself on WhatsApp saying ${NONCE}\""
echo "3) Verify:"
echo "   (a) WhatsApp 'Message Yourself' chat opens."
echo "   (b) Text '${NONCE}' is injected and verified via read-back (Tool Output chip shows ok)."
echo "   (c) Floating HUD pill displays the live step (e.g., 'Typing text...')."
echo "   (d) Run tree exclusion check while HUD is visible:"
echo "       adb shell uiautomator dump /sdcard/vole_dump.xml && adb shell cat /sdcard/vole_dump.xml | grep -q 'hud_stop' && echo '[FAIL] HUD leaked!' || echo '[PASS] HUD excluded from tree.'"
echo "   (e) Mid-run STOP test: tap HUD STOP button during a multi-step run and confirm halt within 1 step."
echo "   (f) Approve Send once, then press Enter here to check UI dump for nonce bubble."
echo "   (note) Optional on-device screenshot of live cross-app TYPE_ACCESSIBILITY_OVERLAY pill over WhatsApp:"
echo "          adb exec-out screencap -p > docs/screenshots/live-overlay-hud.png"

if [ -t 0 ]; then
  read -r -p "Press Enter once you completed the Send step (or 's' to skip): " ANS
  if [[ "${ANS:-}" != "s" && "${ANS:-}" != "S" ]]; then
    adb shell uiautomator dump /sdcard/vole_smoke_dump.xml >/dev/null
    DUMP="$(adb shell cat /sdcard/vole_smoke_dump.xml | tr -d '\r')"
    if echo "${DUMP}" | grep -q "hud_stop"; then
      echo "[FAIL] Floating HUD leaked into accessibility dump!"
      FAILURES=$((FAILURES + 1))
    else
      echo "[PASS] Floating HUD excluded from accessibility dump."
    fi
    if echo "${DUMP}" | grep -q "${NONCE}"; then
      echo "[PASS] Nonce bubble '${NONCE}' verified on screen."
    else
      echo "[FAIL] Nonce bubble '${NONCE}' not found on screen."
      FAILURES=$((FAILURES + 1))
    fi
    adb shell rm -f /sdcard/vole_smoke_dump.xml >/dev/null || true
  fi
fi

echo
if [ "${FAILURES}" -eq 0 ]; then
  echo "=== RESULT: ALL AUTOMATED CHECKS PASSED ==="
  exit 0
else
  echo "=== RESULT: ${FAILURES} CHECK(S) FAILED ==="
  exit 1
fi
