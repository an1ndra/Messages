#!/usr/bin/env bash
# Grant all runtime permissions the app can hold silently (useful for scripted runs).
source "$(dirname "$0")/env.sh"

for p in SEND_SMS RECEIVE_SMS READ_SMS WRITE_SMS RECEIVE_MMS RECEIVE_WAP_PUSH \
         READ_CONTACTS ACCESS_COARSE_LOCATION POST_NOTIFICATIONS RECORD_AUDIO \
         READ_PHONE_STATE SCHEDULE_EXACT_ALARM; do
    adb_ shell pm grant "$PKG" "android.permission.$p" >/dev/null 2>&1 \
        && echo "[granted] $p" || true
done
adb_ shell cmd role add-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1 || true
exit 0
