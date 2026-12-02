# The fork's fixed signing key

`openphoneuse-fixed.jks` signs every APK built from this fork — in Actions and on a machine alike — so a new build
installs as an update over the one already on the phone instead of asking for the app to be uninstalled first.

Android accepts an update only when the new APK is signed by the same certificate as the installed one and carries a
higher `versionCode`. Before this key existed, each Actions run signed with the runner's throwaway debug key, whose
private key is deleted with the runner; nothing could update those installs.

- Certificate SHA-256: `F5:07:93:FA:75:DF:A2:9F:AB:03:A0:8E:91:C8:8F:E5:10:FE:21:DD:C1:77:FC:E5:2B:42:16:AC:1C:AE:B7:3C`
- Alias `openphoneuse`, RSA 4096, `SHA256withRSA`, valid until 2056-11-24.
- `signing.properties` holds the passwords, because the build must work on any machine and in a workflow with no
  secrets available.

The key is committed on purpose and is therefore public: anyone can read it and sign an APK that Android would accept
as an update to an install of this fork. Treat an APK from anywhere other than this repository's Actions runs as
untrusted, and keep installing only the artifact this repository builds. It is not the key upstream OpenPhoneUse uses
for releases, and it does not allow publishing to any store.

Losing either file means no future build can update the installed app; keep a copy. To raise the version for a new
build, raise both `versionCode` and `versionName` in `app/build.gradle.kts`.
