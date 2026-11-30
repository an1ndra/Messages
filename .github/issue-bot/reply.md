<!-- issue-bot:v1 -->
Automated reply. A human reads every issue; the rest is standard for this tracker.

**If this is about MMS, pictures, voice notes or group messages**, I need the MMS
log, because the failure is invisible from the outside:

1. Reproduce it in Messages: send or receive the MMS that fails, and let it fail.
2. Open Settings -> Advanced -> Diagnostics.
3. Tap **Copy**, and paste it here inside a code block.

That report carries the `--- MMS ---` and `--- MMS activity ---` sections: the
MMSC response, the download result and HTTP status, the carrier's limits. The
trace keeps the last 32 events of the current app session only, so copy it
straight after reproducing; restarting the app clears it. A screenshot helps me
see the failure, but text in a picture cannot be searched, so the copy is what
matters.

**If this is a bug**, add the app version (Settings -> About, or the release you
downloaded), your Android version and phone model, whether you installed from
F-Droid or GitHub, numbered steps, and what you expected against what happened.
Screenshots are welcome for anything visual.

**If this is a feature request**, the honest position: this is a personal-use
app, so there is about a 30% chance I implement it and a 70% chance I close it
as not planned. If Google Messages already does it, say so, and it goes on the
parity list instead, because matching Google Messages is the one case where new
surface gets built.

**In every case**, a report I can act on has what happened, what you expected,
the steps, and the version.
