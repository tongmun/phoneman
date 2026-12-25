#!/usr/bin/env bash
# Run in the same directory as the disposable server.crt. Build debug only.
set -euo pipefail
app=${1:?provide an isolated generated android/cli directory}/app
test -f server.crt
test ! -d "$app/src/debug/res"
d="$app/src/debug"
mkdir -p "$d/res/xml" "$d/res/raw"
cp server.crt "$d/res/raw/fixture.crt"
echo '<network-security-config><base-config cleartextTrafficPermitted="false"><trust-anchors><certificates src="@raw/fixture"/></trust-anchors></base-config></network-security-config>' > "$d/res/xml/local.xml"
sed -i -e 's/<application /<application android:networkSecurityConfig="@xml\/local" /' -e '/<application /a\    <meta-data android:name="phoneman.imageRecipient" android:value="imageman"/>\n    <meta-data android:name="phoneman.talkRecipient" android:value="talkman"/>' "$d/AndroidManifest.xml"
sed -i 's@https://jw.tongmun.com@https://localhost:18449@' "$app/src/main/kotlin/yongol/app/Contract.kt"
grep -q 'ORIGIN = "https://localhost:18449"' "$app/src/main/kotlin/yongol/app/Contract.kt"
