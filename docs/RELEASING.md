# Releasing

Every push to `main` becomes a release. Nothing has to be edited by hand:

| | |
|---|---|
| Version code | The number of commits on `main` |
| Version name | `1.0.<version code>` |
| Tag | `v1.0.<version code>` |
| Files | One signed APK per CPU type, one universal, `SHA256SUMS.txt`, and `update.json`, which the app reads to find new versions |
| "What's new" | The commit titles since the last release |

A commit message with `[skip ci]` is pushed without a release. Never rewrite the history of `main` to fewer commits: the
version code would go down, and Android refuses older versions.

## The signing key

Four repository secrets under *Settings › Secrets and variables › Actions*:

| Secret | Value |
|---|---|
| `KEYSTORE_BASE64` | The keystore file as text: `base64 -w0 my-key.jks` (macOS: `base64 -i my-key.jks`) |
| `KEYSTORE_PASSWORD` | Password of the keystore |
| `KEY_ALIAS` | Name of the key in it: `keytool -list -keystore my-key.jks` |
| `KEY_PASSWORD` | Password of the key; usually the same as that of the keystore |

Without them the workflow builds and tests but publishes nothing, and says so. After adding them, run it again under
*Actions › Release › Run workflow*.

Keep a copy of the keystore. An app can only be updated by one signed with the same key.

To sign on your own computer, put `storeFile`, `storePassword`, `keyAlias` and `keyPassword` in `keystore.properties` in the project folder,
which git ignores, and run `./gradlew :app:assembleRelease -Pbuild=<number>`.

## Native libraries

[native.yml](../.github/workflows/native.yml) builds FFmpeg and its codecs, which takes about a quarter of an hour, and keeps them as a
pre-release `native-<hash>`. Later builds download them from there. They are built again only after a change in `native/` or in
that workflow. Older `native-…` pre-releases can be deleted.
