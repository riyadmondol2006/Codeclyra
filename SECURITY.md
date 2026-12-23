# Security

Please report a vulnerability privately with GitHub's
[Report a vulnerability](https://github.com/riyadmondol2006/Codeclyra/security/advisories/new) form rather than in a
public issue. Include the app version, the phone and the steps, and the file if it is one that triggers the problem.
Only the newest release gets fixes.

## How updates are protected

- The app reads `update.json` of this repository's newest release over HTTPS and refuses any other kind of address.
- A downloaded APK must match the size and SHA-256 in that file, be the same app with the announced version, and be signed with the
  **same key as the installed app**. Android checks the signature again.
- Releases are built from `main` by GitHub Actions. The signing key exists only as an encrypted repository secret, and
  pull requests cannot read it.

## Media files

Files are read by FFmpeg in a separate process without network support, so a broken file can end a conversion but not
the app.
